package com.projlife.cost.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.projlife.common.api.PageReq;
import com.projlife.common.api.PageResp;
import com.projlife.common.context.LoginUser;
import com.projlife.common.context.UserContextHolder;
import com.projlife.common.enums.DataScope;
import com.projlife.cost.entity.KbCard;
import com.projlife.cost.entity.KbCardLog;
import com.projlife.cost.entity.KbCooperation;
import com.projlife.cost.entity.KbMetricDef;
import com.projlife.cost.entity.KbMetricSnapshot;
import com.projlife.cost.mapper.KbCardLogMapper;
import com.projlife.cost.mapper.KbCardMapper;
import com.projlife.cost.mapper.KbCooperationMapper;
import com.projlife.cost.mapper.KbMetricDefMapper;
import com.projlife.cost.mapper.KbMetricSnapshotMapper;
import com.projlife.cost.vo.KbRedLightVO;
import com.projlife.security.auth.DeptTreeProvider;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 九板红灯预警聚合（R45，docs/KB-REDLIGHT-ROLES.md）。
 * 数据源：kb_card（BLOCKED/ESCALATED）+ kb_metric_snapshot（RED/YELLOW 最新期）；
 * 可见范围按登录用户数据范围档位过滤（ALL 全部 / DEPT·DEPT_SUB 责任人同部门 / SELF·PROJECT 本人名下或本人创建）；
 * severity 展示分级：CRITICAL（已升级）/ HIGH（红灯/指标红灯）/ MEDIUM（指标黄灯，关注级）。
 */
@Service
public class KbRedLightService {

    /** 单次聚合上限（红灯属异常态，常态远小于此；防御性兜底） */
    private static final int CARD_SCAN_LIMIT = 500;

    private final KbCardMapper cardMapper;
    private final KbCardLogMapper logMapper;
    private final KbCooperationMapper coopMapper;
    private final KbMetricSnapshotMapper snapshotMapper;
    private final KbMetricDefMapper defMapper;
    private final DeptTreeProvider deptTreeProvider;

    public KbRedLightService(KbCardMapper cardMapper, KbCardLogMapper logMapper,
                             KbCooperationMapper coopMapper, KbMetricSnapshotMapper snapshotMapper,
                             KbMetricDefMapper defMapper, DeptTreeProvider deptTreeProvider) {
        this.cardMapper = cardMapper;
        this.logMapper = logMapper;
        this.coopMapper = coopMapper;
        this.snapshotMapper = snapshotMapper;
        this.defMapper = defMapper;
        this.deptTreeProvider = deptTreeProvider;
    }

    /** 红灯列表（scope 过滤 + 分级 + 排序 + 内存分页：双数据源合并后量级小，页内装饰日志/协同） */
    public PageResp<KbRedLightVO> list(PageReq pageReq, Long boardId, boolean mineOnly,
                                       String levelsCsv, String orderBy) {
        LoginUser me = requireUser();
        DataScope scope = DataScope.of(me.getDataScope());
        List<KbRedLightVO> all = merge(scope, me, boardId);

        if (mineOnly) {
            // "仅与我相关"：我名下（责任人）或我创建的卡片；指标行无责任人维度，mineOnly 时排除
            all = all.stream().filter(vo -> "CARD".equals(vo.getType())
                    && (me.getUserId().equals(vo.getOwnerId()) || me.getUserCode().equals(vo.getCreatedBy()))
            ).collect(Collectors.toList());
        }

        Set<String> levels = (levelsCsv == null || levelsCsv.isBlank())
                ? Set.of("CRITICAL", "HIGH")
                : Set.of(levelsCsv.toUpperCase().split(","));
        all = all.stream().filter(vo -> levels.contains(vo.getSeverity())).collect(Collectors.toList());

        sort(all, orderBy);

        long total = all.size();
        int from = Math.min((pageReq.getPageNum() - 1) * pageReq.getPageSize(), all.size());
        int to = Math.min(from + pageReq.getPageSize(), all.size());
        PageResp<KbRedLightVO> resp = new PageResp<>();
        resp.setTotal(total);
        resp.setPages((total + pageReq.getPageSize() - 1) / pageReq.getPageSize());
        resp.setRecords(new ArrayList<>(all.subList(from, to)));
        return resp;
    }

    /** 驾驶舱统计：总量 / 等级占比 / 板（部门）分布 / 近 8 周闭环时效 */
    public Map<String, Object> stats() {
        LoginUser me = requireUser();
        List<KbRedLightVO> all = merge(DataScope.of(me.getDataScope()), me, null);

        Map<String, Long> bySeverity = all.stream().collect(Collectors.groupingBy(
                KbRedLightVO::getSeverity, Collectors.counting()));
        Map<String, Long> severity = new LinkedHashMap<>();
        severity.put("CRITICAL", bySeverity.getOrDefault("CRITICAL", 0L));
        severity.put("HIGH", bySeverity.getOrDefault("HIGH", 0L));
        severity.put("MEDIUM", bySeverity.getOrDefault("MEDIUM", 0L));

        Map<String, Long> byBoard = new LinkedHashMap<>();
        all.stream().collect(Collectors.groupingBy(
                vo -> vo.getBoardName() == null ? "未归属" : vo.getBoardName(), Collectors.counting()))
                .entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                .forEach(e -> byBoard.put(e.getKey(), e.getValue()));

        // 闭环时效：DONE 流转日志 × 卡片创建时间 → 近 8 周（按周起始日聚合）平均闭环天数
        List<KbCardLog> closes = logMapper.selectList(new LambdaQueryWrapper<KbCardLog>()
                .eq(KbCardLog::getToStatus, "DONE")
                .orderByDesc(KbCardLog::getId)
                .last("LIMIT 500"));
        List<Long> cardIds = closes.stream().map(KbCardLog::getCardId).distinct().collect(Collectors.toList());
        Map<Long, LocalDateTime> cardCreatedAt = cardIds.isEmpty() ? Map.of()
                : cardMapper.selectBatchIds(cardIds).stream()
                        .collect(Collectors.toMap(KbCard::getId, KbCard::getCreatedAt));

        List<Map<String, Object>> weeks = new ArrayList<>();
        double overall = 0;
        if (!closes.isEmpty() && !cardCreatedAt.isEmpty()) {
            Map<String, List<Double>> buckets = new LinkedHashMap<>();
            for (KbCardLog log : closes) {
                LocalDateTime createdAt = cardCreatedAt.get(log.getCardId());
                if (createdAt == null || log.getCreatedAt() == null) {
                    continue;
                }
                double days = Math.max(0, ChronoUnit.HOURS.between(createdAt, log.getCreatedAt()) / 24.0);
                LocalDate weekStart = log.getCreatedAt().toLocalDate()
                        .minusDays((log.getCreatedAt().getDayOfWeek().getValue() + 6) % 7);
                buckets.computeIfAbsent(weekStart.format(DateTimeFormatter.ofPattern("MM-dd")),
                        k -> new ArrayList<>()).add(days);
            }
            List<String> keys = new ArrayList<>(buckets.keySet());
            List<String> last8 = keys.subList(Math.max(0, keys.size() - 8), keys.size());
            double sum = 0;
            int n = 0;
            for (String key : last8) {
                List<Double> vals = buckets.get(key);
                sum += vals.stream().mapToDouble(Double::doubleValue).sum();
                n += vals.size();
                weeks.add(Map.of("label", key,
                        "avgDays", Math.round(vals.stream().mapToDouble(Double::doubleValue).average().orElse(0) * 10) / 10.0,
                        "count", vals.size()));
            }
            overall = n == 0 ? 0 : Math.round(sum / n * 10) / 10.0;
        }

        Map<String, Object> out = new HashMap<>();
        out.put("total", all.size());
        out.put("overdue", all.stream().filter(vo -> vo.getOverdueDays() != null && vo.getOverdueDays() > 0).count());
        out.put("severity", severity);
        out.put("boards", byBoard.entrySet().stream().map(e -> Map.of("name", e.getKey(), "count", e.getValue()))
                .collect(Collectors.toList()));
        Map<String, Object> closure = new HashMap<>();
        closure.put("avgDays", overall);
        closure.put("weeks", weeks);
        out.put("closure", closure);
        return out;
    }

    // ---------- 内部装配 ----------

    private List<KbRedLightVO> merge(DataScope scope, LoginUser me, Long boardId) {
        boolean scopeSelf = scope == DataScope.SELF || scope == DataScope.PROJECT;
        List<Long> deptIds = null;
        if (scope == DataScope.DEPT && me.getDeptId() != null) {
            deptIds = List.of(me.getDeptId());
        } else if (scope == DataScope.DEPT_SUB && me.getDeptId() != null) {
            deptIds = deptTreeProvider.selfAndSubDeptIds(me.getDeptId());
        }
        // DEPT/DEPT_SUB 无部门归属（第三方账号）→ deptIds=null 宽口径放行，与 DataScopeGuard 备案口径一致
        List<KbRedLightVO> rows = new ArrayList<>(cardMapper.selectRedCards(
                boardId, scopeSelf, me.getUserId(), me.getUserCode(), deptIds));
        decorateCards(rows);
        rows.addAll(loadRedMetrics(scope, me, boardId));
        return rows;
    }

    /** 卡片行批量装饰：severity/滞留/逾期/最近日志/协同计数（两条 IN 批量查询，避免逐卡 N+1） */
    private void decorateCards(List<KbRedLightVO> rows) {
        List<KbRedLightVO> cards = rows.stream()
                .filter(vo -> "CARD".equals(vo.getType()) || vo.getType() == null)
                .collect(Collectors.toList());
        for (KbRedLightVO vo : cards) {
            vo.setType("CARD");
            vo.setEscalated("ESCALATED".equals(vo.getStatus()));
            vo.setSeverity(Boolean.TRUE.equals(vo.getEscalated()) ? "CRITICAL" : "HIGH");
            if (vo.getUpdatedAt() != null) {
                vo.setStaleDays((int) ChronoUnit.DAYS.between(vo.getUpdatedAt().toLocalDate(), LocalDate.now()));
            } else {
                vo.setStaleDays(0);
            }
            if (vo.getPromiseDate() != null) {
                long over = ChronoUnit.DAYS.between(vo.getPromiseDate(), LocalDate.now());
                vo.setOverdueDays(Math.max(0, (int) over));
            } else {
                vo.setOverdueDays(0);
            }
            vo.setReason(vo.getReason() == null ? "" : vo.getReason());
        }
        if (cards.isEmpty()) {
            return;
        }
        List<Long> ids = cards.stream().map(KbRedLightVO::getId).collect(Collectors.toList());
        Map<Long, List<KbCardLog>> logsByCard = logMapper.selectList(new LambdaQueryWrapper<KbCardLog>()
                        .in(KbCardLog::getCardId, ids)
                        .orderByDesc(KbCardLog::getId))
                .stream().collect(Collectors.groupingBy(KbCardLog::getCardId, Collectors.toList()));
        Map<Long, Long> pendingCoop = coopMapper.selectList(new LambdaQueryWrapper<KbCooperation>()
                        .in(KbCooperation::getCardId, ids)
                        .eq(KbCooperation::getStatus, "PENDING"))
                .stream().collect(Collectors.groupingBy(KbCooperation::getCardId, Collectors.counting()));
        for (KbRedLightVO vo : cards) {
            List<KbCardLog> logs = logsByCard.getOrDefault(vo.getId(), List.of());
            vo.setLogCount(logs.size());
            if (!logs.isEmpty()) {
                KbCardLog last = logs.get(0);
                vo.setLastAction(last.getAction());
                vo.setLastRemark(last.getRemark());
                vo.setLastLogAt(last.getCreatedAt());
            }
            vo.setCoopCount(pendingCoop.getOrDefault(vo.getId(), 0L).intValue());
        }
    }

    /** 指标红灯/黄灯（最新期）：SELF/PROJECT 档仅见"本人有卡片"的板 */
    private List<KbRedLightVO> loadRedMetrics(DataScope scope, LoginUser me, Long boardId) {
        List<KbMetricSnapshot> snaps = snapshotMapper.selectList(new LambdaQueryWrapper<KbMetricSnapshot>()
                .in(KbMetricSnapshot::getStatus, "RED", "YELLOW"));
        // 每个指标只保留最新期（period 为 yyyy-MM 字典序即时间序）
        Map<String, KbMetricSnapshot> latest = new HashMap<>();
        for (KbMetricSnapshot s : snaps) {
            KbMetricSnapshot kept = latest.get(s.getMetricCode());
            if (kept == null || s.getPeriod().compareTo(kept.getPeriod()) > 0) {
                latest.put(s.getMetricCode(), s);
            }
        }
        if (latest.isEmpty()) {
            return List.of();
        }
        Map<String, KbMetricDef> defs = defMapper.selectList(new LambdaQueryWrapper<KbMetricDef>()
                .in(KbMetricDef::getMetricCode, latest.keySet()))
                .stream().collect(Collectors.toMap(KbMetricDef::getMetricCode, Function.identity()));

        List<Long> myBoardIds = null;
        if (scope == DataScope.SELF || scope == DataScope.PROJECT) {
            myBoardIds = cardMapper.selectList(new LambdaQueryWrapper<KbCard>()
                    .and(w -> w.eq(KbCard::getOwnerId, me.getUserId()).or().eq(KbCard::getCreatedBy, me.getUserCode()))
                    .select(KbCard::getBoardId))
                    .stream().map(KbCard::getBoardId).distinct().collect(Collectors.toList());
        }

        List<KbRedLightVO> out = new ArrayList<>();
        for (Map.Entry<String, KbMetricSnapshot> entry : latest.entrySet()) {
            KbMetricSnapshot snap = entry.getValue();
            KbMetricDef def = defs.get(entry.getKey());
            if (def == null) {
                continue;
            }
            if (boardId != null && !boardId.equals(def.getBoardId())) {
                continue;
            }
            if (myBoardIds != null && !myBoardIds.contains(def.getBoardId())) {
                continue;
            }
            KbRedLightVO vo = new KbRedLightVO();
            vo.setType("METRIC");
            vo.setId(snap.getId());
            vo.setBizKey(def.getMetricCode());
            vo.setBoardId(def.getBoardId());
            vo.setTitle(def.getMetricName() + " 红灯");
            vo.setSeverity("RED".equals(snap.getStatus()) ? "HIGH" : "MEDIUM");
            vo.setStatus(snap.getStatus());
            vo.setMetricValue(snap.getMetricValue());
            vo.setMetricTarget(snap.getTargetValue());
            vo.setPeriod(snap.getPeriod());
            vo.setReason(def.getMetricName() + "：当前值 " + fmt(snap.getMetricValue())
                    + " / 目标 " + fmt(snap.getTargetValue())
                    + (def.getFormula() == null ? "" : " · 口径 " + def.getFormula()));
            vo.setOwnerName("—");
            vo.setStaleDays(0);
            vo.setOverdueDays(0);
            vo.setEscalated(false);
            vo.setLogCount(0);
            vo.setCoopCount(0);
            out.add(vo);
        }
        return out;
    }

    private void sort(List<KbRedLightVO> rows, String orderBy) {
        Comparator<KbRedLightVO> bySeverity = Comparator.comparingInt(vo -> severityRank(vo.getSeverity()));
        Comparator<KbRedLightVO> cmp;
        if ("promise".equals(orderBy)) {
            cmp = Comparator.comparing(KbRedLightVO::getPromiseDate,
                    Comparator.nullsLast(Comparator.naturalOrder()));
        } else if ("board".equals(orderBy)) {
            cmp = Comparator.comparing(KbRedLightVO::getBoardName,
                    Comparator.nullsLast(Comparator.naturalOrder())).thenComparing(bySeverity);
        } else if ("stale".equals(orderBy)) {
            cmp = Comparator.comparing(KbRedLightVO::getStaleDays, Comparator.nullsLast(Comparator.reverseOrder()))
                    .thenComparing(bySeverity);
        } else {
            cmp = bySeverity.thenComparing(vo -> vo.getStaleDays() == null ? 0 : -vo.getStaleDays());
        }
        rows.sort(cmp);
    }

    private LoginUser requireUser() {
        LoginUser me = UserContextHolder.get();
        if (me == null) {
            throw com.projlife.common.exception.BizException.of(401, "未登录或会话过期");
        }
        return me;
    }

    /** 严重度排序权重：CRITICAL=0 / HIGH=1 / MEDIUM=2 */
    private int severityRank(String severity) {
        if ("CRITICAL".equals(severity)) {
            return 0;
        }
        return "HIGH".equals(severity) ? 1 : 2;
    }

    private String fmt(BigDecimal v) {
        return v == null ? "—" : v.stripTrailingZeros().toPlainString();
    }
}
