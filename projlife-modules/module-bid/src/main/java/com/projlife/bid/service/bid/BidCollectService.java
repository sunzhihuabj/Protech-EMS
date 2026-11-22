package com.projlife.bid.service.bid;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.projlife.bid.entity.BidMatch;
import com.projlife.bid.entity.BidNotice;
import com.projlife.bid.entity.BidRaw;
import com.projlife.bid.entity.BidSource;
import com.projlife.bid.mapper.BidMatchMapper;
import com.projlife.bid.mapper.BidNoticeMapper;
import com.projlife.bid.mapper.BidRawMapper;
import com.projlife.bid.mapper.BidSourceMapper;
import com.projlife.common.api.PageReq;
import com.projlife.common.api.PageResp;
import com.projlife.common.exception.BizException;
import com.projlife.common.exception.ErrorCode;
import com.projlife.org.service.code.CodeSequenceService;
import com.projlife.org.service.code.CodeTypes;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 招标采集登记域（C3 拆分）：数据源管理（FR-BID-01 四类 A_OWNER/B_OEM/C_PORTAL/D_MANUAL）/抓取入库
 * 四层去重（FR-BID-06：层1 URL 归一/层2 content_hash UK/层3 跨源同业主同项目合并/层4 变更补遗 parent_id
 * 关联，SEC-R27 并发撞键幂等短路）/数据源与公告查询。
 * 依赖基础层 {@link BidScoreService}（入库即打分 scoreWithActiveRule、打分结果 scoreOf、公告读取 mustGetNotice），
 * 分层无环。审计/权限注解统一保留在外观类 com.projlife.bid.service.BidService。
 */
@Service
public class BidCollectService {

    private final BidSourceMapper sourceMapper;
    private final BidRawMapper rawMapper;
    private final BidNoticeMapper noticeMapper;
    private final BidMatchMapper matchMapper;
    private final CodeSequenceService codeSequenceService;
    private final BidScoreService scoreService;

    public BidCollectService(BidSourceMapper sourceMapper, BidRawMapper rawMapper, BidNoticeMapper noticeMapper,
                             BidMatchMapper matchMapper, CodeSequenceService codeSequenceService,
                             BidScoreService scoreService) {
        this.sourceMapper = sourceMapper;
        this.rawMapper = rawMapper;
        this.noticeMapper = noticeMapper;
        this.matchMapper = matchMapper;
        this.codeSequenceService = codeSequenceService;
        this.scoreService = scoreService;
    }

    // ---------- 数据源（FR-BID-01） ----------

    @Transactional
    public BidSource createSource(BidSource source) {
        if (source.getCategory() == null
                || !source.getCategory().matches("[ABCD]_(OWNER|OEM|PORTAL|MANUAL)")) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "源类别必须为 A_OWNER/B_OEM/C_PORTAL/D_MANUAL");
        }
        if (source.getEntryUrl() == null || source.getEntryUrl().isEmpty()) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "入口 URL 必填");
        }
        source.setSourceCode(codeSequenceService.next(CodeTypes.bidSource(
                source.getCategory().substring(0, 1))));
        if (source.getStatus() == null) {
            source.setStatus("PENDING_REVIEW");
        }
        sourceMapper.insert(source);
        return source;
    }

    /** 启用前必须 robots 检查留痕（FR-BID-02 合规）；禁抓站点不得启用 */
    @Transactional
    public BidSource reviewSource(Long id, String status, Long robotsStatusCode) {
        BidSource source = mustGetSource(id);
        if ("ACTIVE".equals(status)) {
            if (robotsStatusCode == null || robotsStatusCode != 200) {
                throw BizException.blocked("BID-ROBOTS",
                        "robots 未通过（非 200）不得启用抓取，请人工复核站点协议", null);
            }
            source.setRobotsCheckedAt(LocalDateTime.now());
        }
        source.setStatus(status);
        sourceMapper.updateById(source);
        return source;
    }

    // ---------- 抓取入库 + 四层去重（FR-BID-06） ----------

    /**
     * 入库：写原文 + 归一 URL + content_hash 去重 + 跨源合并/变更关联，返回公告与去重结果。
     * 层1 URL 归一去重；层2 content_hash UK；层3 跨源同业主同项目合并（EXACT_MERGED）；
     * 层4 变更/补遗 parent_id 关联（SUPERSEDED 原公告）。
     */
    @Transactional
    public Map<String, Object> ingest(Long sourceId, String url, String title, String content,
                                      String projectName, String lotNo, BigDecimal budgetAmount,
                                      LocalDateTime deadlineAt, String region, Long ownerId,
                                      String changeType) {
        BidSource source = mustGetSource(sourceId);
        if (!"ACTIVE".equals(source.getStatus())) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "数据源未启用，禁止抓取入库");
        }
        String normalizedUrl = normalizeUrl(url);
        String contentHash = sha256(normalizedUrl + "|" + (content == null ? title : content));

        Map<String, Object> result = new HashMap<>();
        // 层 2：content_hash 全局唯一（重复提交不受限频约束，幂等短路）
        BidNotice dupHash = noticeMapper.selectOne(new LambdaQueryWrapper<BidNotice>()
                .eq(BidNotice::getContentHash, contentHash).last("LIMIT 1"));
        if (dupHash != null) {
            result.put("dedup", "HASH_DUPLICATE");
            result.put("noticeId", dupHash.getId());
            result.put("noticeCode", dupHash.getNoticeCode());
            return result;
        }
        // 层 1：URL 归一去重
        BidNotice dupUrl = noticeMapper.selectOne(new LambdaQueryWrapper<BidNotice>()
                .eq(BidNotice::getUrl, normalizedUrl).last("LIMIT 1"));
        if (dupUrl != null) {
            result.put("dedup", "URL_DUPLICATE");
            result.put("noticeId", dupUrl.getId());
            result.put("noticeCode", dupUrl.getNoticeCode());
            return result;
        }
        // 同源频次控制：≥60s（FR-BID-03），仅对新抓取生效
        if (source.getLastWatermark() != null
                && source.getLastWatermark().isAfter(LocalDateTime.now().minusSeconds(60))
                && !"MANUAL".equals(source.getCategory())) {
            throw BizException.of(ErrorCode.TOO_MANY, "同源抓取间隔不得小于 60 秒（FR-BID-03）");
        }

        BidRaw raw = new BidRaw();
        raw.setSourceId(sourceId);
        raw.setBatchNo("BATCH-" + LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE)
                + "-" + source.getId());
        raw.setUrl(normalizedUrl);
        raw.setHttpStatus(200);
        raw.setContentHash(contentHash);
        raw.setFetchedAt(LocalDateTime.now());
        try {
            rawMapper.insert(raw);
        } catch (org.springframework.dao.DuplicateKeyException ex) {
            // SEC-R27：并发同内容抓取撞 uniq_bid_raw_hash——幂等短路回查公告（层 2 语义等价，查后插竞态窗口消除）
            BidNotice dupRaw = noticeMapper.selectOne(new LambdaQueryWrapper<BidNotice>()
                    .eq(BidNotice::getContentHash, contentHash).last("LIMIT 1"));
            if (dupRaw != null) {
                result.put("dedup", "HASH_DUPLICATE");
                result.put("noticeId", dupRaw.getId());
                result.put("noticeCode", dupRaw.getNoticeCode());
                return result;
            }
            throw ex;
        }

        // 层 3：跨源合并——同业主同项目同标段视为同一标的
        if (ownerId != null && projectName != null) {
            BidNotice merged = noticeMapper.selectOne(new LambdaQueryWrapper<BidNotice>()
                    .eq(BidNotice::getOwnerId, ownerId)
                    .eq(BidNotice::getProjectName, projectName)
                    .eq(lotNo != null, BidNotice::getLotNo, lotNo)
                    .eq(BidNotice::getStatus, "ACTIVE")
                    .ne(BidNotice::getSourceId, sourceId)
                    .last("LIMIT 1"));
            if (merged != null) {
                result.put("dedup", "EXACT_MERGED");
                result.put("noticeId", merged.getId());
                result.put("noticeCode", merged.getNoticeCode());
                return result;
            }
        }

        BidNotice notice = new BidNotice();
        notice.setNoticeCode(codeSequenceService.next(
                CodeTypes.bidNotice(LocalDate.now().format(DateTimeFormatter.ofPattern("yyyyMM")))));
        notice.setSourceId(sourceId);
        notice.setUrl(normalizedUrl);
        notice.setContentHash(contentHash);
        notice.setTitle(title);
        notice.setOwnerNameRaw(ownerId == null ? title : null);
        notice.setOwnerId(ownerId);
        notice.setProjectName(projectName);
        notice.setLotNo(lotNo);
        notice.setBudgetAmount(budgetAmount);
        notice.setDeadlineAt(deadlineAt);
        notice.setRegion(region);
        notice.setParseStatus("PARSED");
        notice.setParseBy("TEMPLATE");
        notice.setStatus("ACTIVE");
        // 层 4：变更/补遗关联原公告
        if (changeType != null && !changeType.isEmpty()) {
            BidNotice parent = noticeMapper.selectOne(new LambdaQueryWrapper<BidNotice>()
                    .eq(BidNotice::getProjectName, projectName)
                    .eq(BidNotice::getStatus, "ACTIVE")
                    .eq(BidNotice::getSourceId, sourceId)
                    .isNull(BidNotice::getParentId)
                    .last("LIMIT 1"));
            if (parent != null) {
                notice.setParentId(parent.getId());
                parent.setStatus("SUPERSEDED");
                noticeMapper.updateById(parent);
            }
        }
        try {
            noticeMapper.insert(notice);
        } catch (org.springframework.dao.DuplicateKeyException ex) {
            // SEC-R27：并发撞 uniq_bid_notice_hash——幂等短路（URL 归一去重为层 1 应用层预检：
            // url varchar(1000) 超唯一键 3072 字节上限，前缀键语义失真不加键）
            BidNotice dupNotice = noticeMapper.selectOne(new LambdaQueryWrapper<BidNotice>()
                    .eq(BidNotice::getContentHash, contentHash).last("LIMIT 1"));
            if (dupNotice != null) {
                result.put("dedup", "HASH_DUPLICATE");
                result.put("noticeId", dupNotice.getId());
                result.put("noticeCode", dupNotice.getNoticeCode());
                return result;
            }
            throw ex;
        }
        source.setLastWatermark(LocalDateTime.now());
        sourceMapper.updateById(source);

        scoreService.scoreWithActiveRule(notice);
        result.put("dedup", "NEW");
        result.put("noticeId", notice.getId());
        result.put("noticeCode", notice.getNoticeCode());
        result.put("matchId", scoreService.scoreOf(notice.getId()) == null ? null
                : scoreService.scoreOf(notice.getId()).getId());
        return result;
    }

    // ---------- 查询 ----------

    public PageResp<BidSource> sources(PageReq pageReq, String status) {
        Page<BidSource> page = sourceMapper.selectPage(new Page<>(pageReq.getPageNum(), pageReq.getPageSize()),
                new LambdaQueryWrapper<BidSource>().eq(status != null, BidSource::getStatus, status)
                        .orderByDesc(BidSource::getId));
        return PageResp.of(page.getTotal(), page.getRecords());
    }

    public PageResp<BidNotice> notices(PageReq pageReq, String status, String level) {
        LambdaQueryWrapper<BidNotice> wrapper = new LambdaQueryWrapper<BidNotice>()
                .eq(status != null, BidNotice::getStatus, status)
                .orderByDesc(BidNotice::getId);
        if (level != null) {
            List<BidMatch> matches = matchMapper.selectList(new LambdaQueryWrapper<BidMatch>()
                    .eq(BidMatch::getLevel, level));
            List<Long> noticeIds = new ArrayList<>();
            for (BidMatch m : matches) {
                noticeIds.add(m.getNoticeId());
            }
            if (noticeIds.isEmpty()) {
                return PageResp.of(0, new ArrayList<BidNotice>());
            }
            wrapper.in(BidNotice::getId, noticeIds);
        }
        Page<BidNotice> page = noticeMapper.selectPage(new Page<>(pageReq.getPageNum(), pageReq.getPageSize()), wrapper);
        return PageResp.of(page.getTotal(), page.getRecords());
    }

    public BidNotice noticeDetail(Long id) {
        return scoreService.mustGetNotice(id);
    }

    // ---------- 内部 ----------

    private BidSource mustGetSource(Long id) {
        BidSource source = sourceMapper.selectById(id);
        if (source == null) {
            throw BizException.notFound("数据源不存在: " + id);
        }
        return source;
    }

    /** URL 归一：小写、去默认端口、去 fragment、去 utm_ 与 spm 追踪参数、去尾部斜杠（FR-BID-06 层 1） */
    static String normalizeUrl(String url) {
        String u = url.trim().toLowerCase(Locale.ROOT);
        u = u.replaceFirst("^http://", "https://");
        u = u.replaceAll(":443/", "/");
        int hash = u.indexOf('#');
        if (hash >= 0) {
            u = u.substring(0, hash);
        }
        int q = u.indexOf('?');
        if (q >= 0) {
            StringBuilder kept = new StringBuilder();
            for (String pair : u.substring(q + 1).split("&")) {
                if (pair.isEmpty() || pair.startsWith("utm_") || pair.startsWith("spm")) {
                    continue;
                }
                if (kept.length() > 0) {
                    kept.append('&');
                }
                kept.append(pair);
            }
            u = kept.length() == 0 ? u.substring(0, q) : u.substring(0, q + 1) + kept;
        }
        while (u.endsWith("/") && u.length() > "https://a".length()) {
            u = u.substring(0, u.length() - 1);
        }
        return u;
    }

    static String sha256(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : bytes) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
