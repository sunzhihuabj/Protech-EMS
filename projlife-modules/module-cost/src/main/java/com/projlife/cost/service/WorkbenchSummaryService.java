package com.projlife.cost.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.projlife.cost.entity.KbCard;
import com.projlife.cost.entity.KbMetricSnapshot;
import com.projlife.cost.mapper.KbCardMapper;
import com.projlife.cost.mapper.KbMetricSnapshotMapper;
import com.projlife.org.entity.SysApproval;
import com.projlife.org.entity.SysApprovalNode;
import com.projlife.org.entity.SysUser;
import com.projlife.org.mapper.SysApprovalMapper;
import com.projlife.org.mapper.SysUserMapper;
import com.projlife.org.service.ApprovalService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 工作台聚合（UI 开发包 03 规格阶段二）：GET /api/v1/workbench/summary 只读聚合。
 *
 * <p>四段数据源（metrics/redLights/todos/greeting）互不阻塞：每段独立 try/catch，
 * 单段失败降级 null/空数组，绝不互相拖垮、不造假数（快照缺失的指标 value=null 前端隐藏）。</p>
 *
 * <p>数据源映射：
 * metrics.signing=kb_metric_snapshot CT.AMOUNT.MONTH；
 * metrics.projects=PRJ.PROGRESS.AVG；metrics.overdue=CT.PAYMENT.RATE；
 * metrics.approve=ApprovalService.myPending() 实时数（无快照序列，spark/trend=null）；
 * redLights=kb_card status IN (BLOCKED,ESCALATED)，ESCALATED→RED、BLOCKED→AMBER，等级降序取 10；
 * todos=sys_approval_node PENDING（当前用户）join sys_approval 取 targetDesc/submitter。</p>
 */
@Service
public class WorkbenchSummaryService {

    private static final Logger log = LoggerFactory.getLogger(WorkbenchSummaryService.class);

    /** spark 最少点数（03 规格：spark:number[](≥8点)，不足不给，不造假） */
    private static final int SPARK_MIN_POINTS = 8;

    /** 快照窗口：近 12 期 */
    private static final int SNAPSHOT_WINDOW = 12;

    private final KbMetricSnapshotMapper snapshotMapper;
    private final KbCardMapper cardMapper;
    private final ApprovalService approvalService;
    private final SysApprovalMapper approvalMapper;
    private final SysUserMapper userMapper;

    public WorkbenchSummaryService(KbMetricSnapshotMapper snapshotMapper, KbCardMapper cardMapper,
                                   ApprovalService approvalService, SysApprovalMapper approvalMapper,
                                   SysUserMapper userMapper) {
        this.snapshotMapper = snapshotMapper;
        this.cardMapper = cardMapper;
        this.approvalService = approvalService;
        this.approvalMapper = approvalMapper;
        this.userMapper = userMapper;
    }

    // ==================== 聚合入口 ====================

    /** 只读聚合：四段降级隔离，无任何写操作 */
    public WorkbenchSummary summary() {
        WorkbenchSummary summary = new WorkbenchSummary();
        summary.setGreeting(greeting());
        summary.setToday(today());
        summary.setMetrics(buildMetrics());
        summary.setRedLights(buildRedLights());
        summary.setTodos(buildTodos());
        return summary;
    }

    // ==================== greeting / today ====================

    /** 时段问候：5-11 早上好 / 11-13 中午好 / 13-18 下午好 / 其余 晚上好 */
    String greeting() {
        int hour = LocalTime.now().getHour();
        if (hour >= 5 && hour < 11) {
            return "早上好";
        }
        if (hour >= 11 && hour < 13) {
            return "中午好";
        }
        if (hour >= 13 && hour < 18) {
            return "下午好";
        }
        return "晚上好";
    }

    /** 今天：yyyy-MM-dd + 星期几中文 */
    String today() {
        return LocalDate.now() + " " + chineseWeekDay(LocalDate.now().getDayOfWeek());
    }

    private String chineseWeekDay(DayOfWeek day) {
        switch (day) {
            case MONDAY: return "星期一";
            case TUESDAY: return "星期二";
            case WEDNESDAY: return "星期三";
            case THURSDAY: return "星期四";
            case FRIDAY: return "星期五";
            case SATURDAY: return "星期六";
            default: return "星期日";
        }
    }

    // ==================== metrics（4 项） ====================

    /** 四项指标逐项独立降级：单项失败 value=null，不影响其余三项 */
    private List<Metric> buildMetrics() {
        List<Metric> metrics = new ArrayList<>();
        metrics.add(snapshotMetric("signing", "当月签约额(万)", "CT.AMOUNT.MONTH"));
        metrics.add(snapshotMetric("projects", "项目平均进度%", "PRJ.PROGRESS.AVG"));
        metrics.add(snapshotMetric("overdue", "回款进度%", "CT.PAYMENT.RATE"));
        metrics.add(approveMetric());
        return metrics;
    }

    /** 快照型指标：value/target 取最近一期，trend/spark 取近 12 期（正序） */
    private Metric snapshotMetric(String key, String label, String metricCode) {
        Metric metric = new Metric();
        metric.setKey(key);
        metric.setLabel(label);
        try {
            // 近 12 期快照（period 降序取 12，再反转为正序——与 KbMetricService.trend 同口径）
            List<KbMetricSnapshot> snaps = snapshotMapper.selectList(
                    new LambdaQueryWrapper<KbMetricSnapshot>()
                            .eq(KbMetricSnapshot::getMetricCode, metricCode)
                            .orderByDesc(KbMetricSnapshot::getPeriod)
                            .last("LIMIT " + SNAPSHOT_WINDOW));
            Collections.reverse(snaps);
            if (!snaps.isEmpty()) {
                KbMetricSnapshot latest = snaps.get(snaps.size() - 1);
                metric.setValue(latest.getMetricValue());
                metric.setTarget(latest.getTargetValue());
                metric.setTrend(trendPercent(snaps));
            }
            metric.setSpark(sparkPoints(snaps));
        } catch (Exception ex) {
            log.warn("工作台指标 {} 取数失败，降级 value=null：{}", metricCode, ex.getMessage());
        }
        return metric;
    }

    /** 待审批数：当前用户 PENDING 节点实时计数（无快照序列，spark/trend 不给） */
    private Metric approveMetric() {
        Metric metric = new Metric();
        metric.setKey("approve");
        metric.setLabel("我的待审批");
        try {
            metric.setValue(BigDecimal.valueOf(approvalService.myPending().size()));
        } catch (Exception ex) {
            log.warn("工作台待审批数取数失败，降级 value=null：{}", ex.getMessage());
        }
        return metric;
    }

    /**
     * 环比趋势（百分比 1 位小数）：(本期-上期)/上期*100；
     * 上期缺失或为 0 时不给（不造趋势数）。
     */
    private BigDecimal trendPercent(List<KbMetricSnapshot> snapsAsc) {
        if (snapsAsc.size() < 2) {
            return null;
        }
        BigDecimal current = snapsAsc.get(snapsAsc.size() - 1).getMetricValue();
        BigDecimal previous = snapsAsc.get(snapsAsc.size() - 2).getMetricValue();
        if (current == null || previous == null || previous.signum() == 0) {
            return null;
        }
        return current.subtract(previous)
                .multiply(BigDecimal.valueOf(100))
                .divide(previous, 1, RoundingMode.HALF_UP);
    }

    /** spark 点列（正序）：不足 8 点不给（≥8 契约），绝不补零造假 */
    private List<BigDecimal> sparkPoints(List<KbMetricSnapshot> snapsAsc) {
        List<BigDecimal> points = new ArrayList<>();
        for (KbMetricSnapshot snap : snapsAsc) {
            if (snap.getMetricValue() != null) {
                points.add(snap.getMetricValue());
            }
        }
        return points.size() >= SPARK_MIN_POINTS ? points : null;
    }

    // ==================== redLights ====================

    /**
     * 红灯卡：kb_card status IN (BLOCKED,ESCALATED)。
     * 等级映射 ESCALATED→RED、BLOCKED→AMBER；等级降序（RED 先）+ 新卡在前，limit 10。
     */
    private List<RedLight> buildRedLights() {
        try {
            List<KbCard> cards = cardMapper.selectList(new LambdaQueryWrapper<KbCard>()
                    .in(KbCard::getStatus, "BLOCKED", "ESCALATED")
                    .orderByDesc(KbCard::getStatus)
                    .orderByDesc(KbCard::getId)
                    .last("LIMIT 10"));
            Map<Long, String> ownerNames = resolveUserNames(cards.stream()
                    .map(KbCard::getOwnerId).filter(java.util.Objects::nonNull).distinct()
                    .collect(Collectors.toList()));
            List<RedLight> lights = new ArrayList<>();
            for (KbCard card : cards) {
                RedLight light = new RedLight();
                boolean escalated = "ESCALATED".equals(card.getStatus());
                light.setLevel(escalated ? "RED" : "AMBER");
                light.setBizType("KB_CARD");
                light.setBizId(card.getId());
                light.setTitle(card.getTitle());
                light.setOwner(card.getOwnerId() == null ? null
                        : ownerNames.getOrDefault(card.getOwnerId(), String.valueOf(card.getOwnerId())));
                light.setDetail(card.getBlockReason());
                // 升级灯的 reason 与 KbCardService.escalateRedCards 的流转日志同文案；BLOCKED 用卡点原文，不另造
                light.setReason(escalated ? "红灯超 3 天自动升级上总板" : null);
                lights.add(light);
            }
            return lights;
        } catch (Exception ex) {
            log.warn("工作台红灯列表取数失败，降级空数组：{}", ex.getMessage());
            return new ArrayList<>();
        }
    }

    // ==================== todos ====================

    /**
     * 待办：当前用户 PENDING 审批节点 → join sys_approval（批量 selectById）取
     * targetDesc/submitterId；bizUrl 简化为待办中心 '/approval'（03 规格允许）。
     */
    private List<Todo> buildTodos() {
        try {
            List<SysApprovalNode> nodes = approvalService.myPending();
            if (nodes.isEmpty()) {
                return new ArrayList<>();
            }
            List<Long> approvalIds = nodes.stream().map(SysApprovalNode::getApprovalId)
                    .filter(java.util.Objects::nonNull).distinct().collect(Collectors.toList());
            Map<Long, SysApproval> approvals = approvalIds.isEmpty() ? Map.of()
                    : approvalMapper.selectBatchIds(approvalIds).stream()
                            .collect(HashMap::new, (m, a) -> m.put(a.getId(), a), HashMap::putAll);
            Map<Long, String> userNames = resolveUserNames(approvals.values().stream()
                    .map(SysApproval::getSubmitterId).filter(java.util.Objects::nonNull).distinct()
                    .collect(Collectors.toList()));
            List<Todo> todos = new ArrayList<>();
            for (SysApprovalNode node : nodes) {
                SysApproval approval = approvals.get(node.getApprovalId());
                if (approval == null) {
                    continue;
                }
                Todo todo = new Todo();
                todo.setId(node.getId());
                todo.setType("APPROVAL");
                todo.setTitle("审批：" + safe(approval.getApprovalType()) + " " + safe(approval.getTargetDesc()));
                todo.setBizId(approval.getTargetId());
                todo.setBizUrl("/approval");
                todo.setSubmitter(approval.getSubmitterId() == null ? null
                        : userNames.getOrDefault(approval.getSubmitterId(),
                                String.valueOf(approval.getSubmitterId())));
                todo.setWaitingHours(waitingHours(node.getCreatedAt()));
                todos.add(todo);
            }
            return todos;
        } catch (Exception ex) {
            log.warn("工作台待办取数失败，降级空数组：{}", ex.getMessage());
            return new ArrayList<>();
        }
    }

    /** 等待时长：节点创建（进入等待）至今，小时向上取整；时钟倒挂按 0 */
    Long waitingHours(LocalDateTime createdAt) {
        if (createdAt == null) {
            return null;
        }
        long minutes = Duration.between(createdAt, LocalDateTime.now()).toMinutes();
        return minutes <= 0 ? 0L : (long) Math.ceil(minutes / 60.0);
    }

    /** userId → realName 批量解析（查不到回退 id 字符串，单用户失败不炸整段） */
    private Map<Long, String> resolveUserNames(List<Long> userIds) {
        if (userIds.isEmpty()) {
            return Map.of();
        }
        try {
            return userMapper.selectBatchIds(userIds).stream()
                    .collect(HashMap::new,
                            (m, u) -> m.put(u.getId(), u.getRealName() != null ? u.getRealName() : u.getUsername()),
                            HashMap::putAll);
        } catch (Exception ex) {
            log.warn("工作台用户名解析失败，回退显示 id：{}", ex.getMessage());
            return Map.of();
        }
    }

    private String safe(String value) {
        return value == null ? "" : value;
    }

    // ==================== DTO（03 规格契约，字段名即 JSON 键） ====================

    /** WorkbenchSummary { greeting, today, metrics[4], redLights[], todos[] } */
    public static class WorkbenchSummary {
        private String greeting;
        private String today;
        private List<Metric> metrics;
        private List<RedLight> redLights;
        private List<Todo> todos;

        public String getGreeting() { return greeting; }
        public void setGreeting(String greeting) { this.greeting = greeting; }
        public String getToday() { return today; }
        public void setToday(String today) { this.today = today; }
        public List<Metric> getMetrics() { return metrics; }
        public void setMetrics(List<Metric> metrics) { this.metrics = metrics; }
        public List<RedLight> getRedLights() { return redLights; }
        public void setRedLights(List<RedLight> redLights) { this.redLights = redLights; }
        public List<Todo> getTodos() { return todos; }
        public void setTodos(List<Todo> todos) { this.todos = todos; }
    }

    /** Metric { key:'signing'|'projects'|'overdue'|'approve', label, value?, target?, trend?, spark? } */
    public static class Metric {
        private String key;
        private String label;
        private BigDecimal value;
        private BigDecimal target;
        /** 环比百分比，1 位小数 */
        private BigDecimal trend;
        /** 近 12 期正序点列（≥8 点才有） */
        private List<BigDecimal> spark;

        public String getKey() { return key; }
        public void setKey(String key) { this.key = key; }
        public String getLabel() { return label; }
        public void setLabel(String label) { this.label = label; }
        public BigDecimal getValue() { return value; }
        public void setValue(BigDecimal value) { this.value = value; }
        public BigDecimal getTarget() { return target; }
        public void setTarget(BigDecimal target) { this.target = target; }
        public BigDecimal getTrend() { return trend; }
        public void setTrend(BigDecimal trend) { this.trend = trend; }
        public List<BigDecimal> getSpark() { return spark; }
        public void setSpark(List<BigDecimal> spark) { this.spark = spark; }
    }

    /** RedLight { level:'RED'|'AMBER', bizType, bizId, title, owner, detail, reason } */
    public static class RedLight {
        private String level;
        private String bizType;
        private Long bizId;
        private String title;
        private String owner;
        private String detail;
        private String reason;

        public String getLevel() { return level; }
        public void setLevel(String level) { this.level = level; }
        public String getBizType() { return bizType; }
        public void setBizType(String bizType) { this.bizType = bizType; }
        public Long getBizId() { return bizId; }
        public void setBizId(Long bizId) { this.bizId = bizId; }
        public String getTitle() { return title; }
        public void setTitle(String title) { this.title = title; }
        public String getOwner() { return owner; }
        public void setOwner(String owner) { this.owner = owner; }
        public String getDetail() { return detail; }
        public void setDetail(String detail) { this.detail = detail; }
        public String getReason() { return reason; }
        public void setReason(String reason) { this.reason = reason; }
    }

    /** Todo { id, type, title, bizId, bizUrl, submitter, waitingHours(向上取整), amount? } */
    public static class Todo {
        private Long id;
        private String type;
        private String title;
        private Long bizId;
        private String bizUrl;
        private String submitter;
        private Long waitingHours;
        private BigDecimal amount;

        public Long getId() { return id; }
        public void setId(Long id) { this.id = id; }
        public String getType() { return type; }
        public void setType(String type) { this.type = type; }
        public String getTitle() { return title; }
        public void setTitle(String title) { this.title = title; }
        public Long getBizId() { return bizId; }
        public void setBizId(Long bizId) { this.bizId = bizId; }
        public String getBizUrl() { return bizUrl; }
        public void setBizUrl(String bizUrl) { this.bizUrl = bizUrl; }
        public String getSubmitter() { return submitter; }
        public void setSubmitter(String submitter) { this.submitter = submitter; }
        public Long getWaitingHours() { return waitingHours; }
        public void setWaitingHours(Long waitingHours) { this.waitingHours = waitingHours; }
        public BigDecimal getAmount() { return amount; }
        public void setAmount(BigDecimal amount) { this.amount = amount; }
    }
}
