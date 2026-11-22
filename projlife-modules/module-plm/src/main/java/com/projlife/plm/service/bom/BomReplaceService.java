package com.projlife.plm.service.bom;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.projlife.common.context.UserContextHolder;
import com.projlife.common.exception.BizException;
import com.projlife.common.exception.ErrorCode;
import com.projlife.org.service.code.CodeSequenceService;
import com.projlife.org.service.code.CodeTypes;
import com.projlife.plm.entity.BomChange;
import com.projlife.plm.entity.BomChangeImpact;
import com.projlife.plm.entity.BomHeader;
import com.projlife.plm.entity.BomLine;
import com.projlife.plm.mapper.BomChangeImpactMapper;
import com.projlife.plm.mapper.BomChangeMapper;
import com.projlife.plm.mapper.BomHeaderMapper;
import com.projlife.plm.mapper.BomLineMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * BOM 替换/ECN 域（C3 拆分）：发布（release）/ECN 台账与变更/版本发布（publishEcn）。
 * 依赖基础层 BomStructureService（mustGet/linesOf/create/copyLine）与校验域 BomValidateService（release 前置校验）。
 * 注意：publishEcn → release 保持同类自调用（拆分前即为自调用，Spring 代理不拦截）。
 * 审计注解统一保留在外观类 com.projlife.plm.service.BomService，保持内部互调不产生审计记录的既有行为。
 */
@Service
public class BomReplaceService {

    private final BomStructureService structureService;
    private final BomValidateService validateService;
    private final BomHeaderMapper headerMapper;
    private final BomLineMapper lineMapper;
    private final BomChangeMapper changeMapper;
    private final BomChangeImpactMapper impactMapper;
    private final CodeSequenceService codeSequenceService;

    public BomReplaceService(BomStructureService structureService, BomValidateService validateService,
                             BomHeaderMapper headerMapper, BomLineMapper lineMapper,
                             BomChangeMapper changeMapper, BomChangeImpactMapper impactMapper,
                             CodeSequenceService codeSequenceService) {
        this.structureService = structureService;
        this.validateService = validateService;
        this.headerMapper = headerMapper;
        this.lineMapper = lineMapper;
        this.changeMapper = changeMapper;
        this.impactMapper = impactMapper;
        this.codeSequenceService = codeSequenceService;
    }

    /** FR-PLM-26 + BR-PLM-01：发布——全量校验无 ERROR 才可发布；原子切换现行 */
    @Transactional
    public Map<String, Object> release(Long bomId) {
        BomHeader header = structureService.mustGet(bomId);
        if (!"DRAFT".equals(header.getStatus()) && !"REVIEW".equals(header.getStatus())) {
            throw BizException.badRequest("仅草稿/审核中可发布（E-19）");
        }
        List<Map<String, Object>> issues = validateService.validate(bomId);
        List<Map<String, Object>> errors = issues.stream()
                .filter(i -> "ERROR".equals(i.get("level"))).collect(java.util.stream.Collectors.toList());
        if (!errors.isEmpty()) {
            throw BizException.badRequest("存在 " + errors.size() + " 个 ERROR 级校验问题，不可发布（06 册 §5.1）")
                    .with("issues", errors);
        }
        // SEC-R26 + BR-PLM-01：先对 header 状态做 CAS 抢占——并发双发布只有一个能从 DRAFT/REVIEW 迁移，
        // 现行标记/发布人/发布时间随 CAS 原子落位（状态不经无条件 updateById）
        int claimed = headerMapper.update(null, new LambdaUpdateWrapper<BomHeader>()
                .eq(BomHeader::getId, bomId)
                .in(BomHeader::getStatus, "DRAFT", "REVIEW")
                .set(BomHeader::getStatus, "RELEASED")
                .set(BomHeader::getIsCurrent, 1)
                .set(BomHeader::getReleasedAt, LocalDateTime.now())
                .set(BomHeader::getReleasedBy, UserContextHolder.currentUserCode()));
        if (claimed == 0) {
            throw BizException.badRequest("仅草稿/审核中可发布（E-19）");
        }
        // BR-PLM-01：同对象唯一现行——条件更新清旧（只清 isCurrent=1 的行，排除自身，杜绝读-改-写清旧）
        headerMapper.update(null, new LambdaUpdateWrapper<BomHeader>()
                .eq(BomHeader::getBomForm, header.getBomForm())
                .eq(BomHeader::getBomView, header.getBomView())
                .eq(BomHeader::getProductLine, header.getProductLine())
                .eq(BomHeader::getProductModel, header.getProductModel())
                .eq(BomHeader::getIsCurrent, 1)
                .ne(BomHeader::getId, bomId)
                .set(BomHeader::getIsCurrent, 0));
        Map<String, Object> result = new HashMap<>();
        result.put("bomNo", header.getBomNo());
        result.put("status", "RELEASED");
        result.put("warnings", issues.stream().filter(i -> "WARN".equals(i.get("level"))).count());
        return result;
    }

    /** ECN 台账（审批列表数据源，SPRINT-ORPHAN1 转正） */
    public List<BomChange> ecnList(String status) {
        LambdaQueryWrapper<BomChange> wrapper = new LambdaQueryWrapper<BomChange>()
                .orderByDesc(BomChange::getId);
        if (status != null && !status.isEmpty()) {
            wrapper.eq(BomChange::getStatus, status);
        }
        return changeMapper.selectList(wrapper);
    }

    /** FR-PLM-28/30 + BR-09：ECN 变更（旧料处置必填 ≥10 字） */
    @Transactional
    public Long createEcn(BomChange change) {
        BomHeader header = structureService.mustGet(change.getBomHeaderId());
        String disposal = change.getOldDisposalPlan();
        if (disposal == null || disposal.trim().length() < 10) {
            throw BizException.of(ErrorCode.BLOCKED, "BOM 变更未附旧料处置方案，拒绝提交")
                    .with("blockCode", "BR-09")
                    .with("suggestion", "填写处置方案：优先领用/改制/退供应商/报废/客户消化 + 说明");
        }
        if (change.getImpactConfirmed() == null || change.getImpactConfirmed() != 1) {
            throw BizException.badRequest("影响清单未确认，拒绝进入审批（FR-PLM-30）");
        }
        change.setChangeNo(codeSequenceService.next(CodeTypes.ecn(
                String.valueOf(java.time.LocalDate.now().getYear()))));
        change.setStatus("SUBMITTED");
        changeMapper.insert(change);
        // FR-PLM-29：影响清单自动生成（S3 阶段库存/在制数据未建，生成行框架由确认页补数，A-16）
        for (BomLine line : structureService.linesOf(header.getId())) {
            BomChangeImpact impact = new BomChangeImpact();
            impact.setChangeId(change.getId());
            impact.setImpactType("STOCK");
            impact.setMaterialId(line.getMaterialId());
            impact.setQty(BigDecimal.ZERO);
            impact.setAmount(BigDecimal.ZERO);
            impact.setAction("待 S4 库存数据接入后自动计算");
            impactMapper.insert(impact);
        }
        return change.getId();
    }

    /** FR-PLM-32：批准发布——新版本置现行、旧版 OBSOLETE */
    @Transactional
    public Map<String, Object> publishEcn(Long changeId, boolean approved) {
        BomChange change = changeMapper.selectById(changeId);
        if (change == null) {
            throw BizException.notFound("ECN 不存在");
        }
        if ("PUBLISHED".equals(change.getStatus()) || "REJECTED".equals(change.getStatus())) {
            throw BizException.badRequest("ECN 已终态");
        }
        // SEC-R26：CAS 守卫——REJECTED 迁移用 .ne 双终态条件更新，并发双审批只有一个落位
        if (!approved) {
            int rejected = changeMapper.update(null, new LambdaUpdateWrapper<BomChange>()
                    .eq(BomChange::getId, changeId)
                    .ne(BomChange::getStatus, "PUBLISHED")
                    .ne(BomChange::getStatus, "REJECTED")
                    .set(BomChange::getStatus, "REJECTED"));
            if (rejected == 0) {
                throw BizException.badRequest("ECN 已终态");
            }
            Map<String, Object> result = new HashMap<>();
            result.put("status", "REJECTED");
            return result;
        }
        // 新版本：从当前版本复制行 → is_current 切换 → 旧版 OBSOLETE
        BomHeader oldHeader = structureService.mustGet(change.getBomHeaderId());
        String newVersion = bumpVersion(oldHeader.getVersion());
        // SEC-R26：CAS 守卫——PUBLISHED 迁移与审批人/发布时间/新版本号随 CAS 原子落位
        int published = changeMapper.update(null, new LambdaUpdateWrapper<BomChange>()
                .eq(BomChange::getId, changeId)
                .ne(BomChange::getStatus, "PUBLISHED")
                .ne(BomChange::getStatus, "REJECTED")
                .set(BomChange::getStatus, "PUBLISHED")
                .set(BomChange::getApprovedBy, UserContextHolder.currentUserId())
                .set(BomChange::getPublishedAt, LocalDateTime.now())
                .set(BomChange::getNewVersion, newVersion));
        if (published == 0) {
            throw BizException.badRequest("ECN 已终态");
        }

        BomHeader newHeader = new BomHeader();
        newHeader.setBomForm(oldHeader.getBomForm());
        newHeader.setBomView(oldHeader.getBomView());
        newHeader.setProductLine(oldHeader.getProductLine());
        newHeader.setProductModel(oldHeader.getProductModel());
        newHeader.setMdProjectId(oldHeader.getMdProjectId());
        newHeader.setBaseBomId(oldHeader.getBaseBomId());
        newHeader.setDerivedFrom(oldHeader.getDerivedFrom());
        Long newId = structureService.create(newHeader);
        // create() 统一置 V1.0，ECN 新版本号在此覆盖（FR-PLM-26：V{n} 递增）
        newHeader.setId(newId);
        newHeader.setVersion(newVersion);
        headerMapper.updateById(newHeader);
        for (BomLine line : structureService.linesOf(oldHeader.getId())) {
            lineMapper.insert(structureService.copyLine(newId, line));
        }
        release(newId);
        // SEC-R26：CAS 守卫——旧版 OBSOLETE 以读到的旧状态为比较值条件落位（并发重复发布不回写）
        headerMapper.update(null, new LambdaUpdateWrapper<BomHeader>()
                .eq(BomHeader::getId, oldHeader.getId())
                .eq(BomHeader::getStatus, oldHeader.getStatus())
                .set(BomHeader::getStatus, "OBSOLETE")
                .set(BomHeader::getIsCurrent, 0));
        Map<String, Object> result = new HashMap<>();
        result.put("newBomId", newId);
        result.put("newVersion", newVersion);
        return result;
    }

    private String bumpVersion(String version) {
        if (version == null || !version.matches("V\\d+\\.\\d+")) {
            return "V2.0";
        }
        String[] parts = version.substring(1).split("\\.");
        return "V" + (Integer.parseInt(parts[0]) + 1) + ".0";
    }
}
