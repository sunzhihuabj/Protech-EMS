package com.projlife.cost.vo;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 红灯预警聚合视图行（R45，docs/KB-REDLIGHT-ROLES.md §四）。
 * type=CARD 来自 kb_card（BLOCKED/ESCALATED）；type=METRIC 来自 kb_metric_snapshot（RED/YELLOW 最新期）。
 * severity 为展示分级：CRITICAL（已升级）/ HIGH（红灯）/ MEDIUM（指标黄灯，关注级）。
 */
public class KbRedLightVO {

    /** CARD / METRIC */
    private String type;

    /** 行主键（CARD=卡片 id；METRIC=快照 id） */
    private Long id;

    /** CARD=cardNo / METRIC=metricCode */
    private String bizKey;

    private Long boardId;

    private String boardName;

    private String title;

    /** CRITICAL / HIGH / MEDIUM */
    private String severity;

    /** 卡片状态（CARD）/ 指标灯色（METRIC） */
    private String status;

    /** 触发原因：卡点说明 或 指标值 vs 目标 + 公式 */
    private String reason;

    /** 关联业务单据（CARD） */
    private String bizType;

    private String bizNo;

    private Long ownerId;

    private String ownerName;

    private Long ownerDeptId;

    /** 预计闭环时间（承诺日；METRIC 无） */
    private LocalDate promiseDate;

    /** 逾期天数（承诺日已过为正数） */
    private Integer overdueDays;

    /** 红灯滞留天数（按最近一次状态变更时间起算） */
    private Integer staleDays;

    /** 是否已升级上总板 */
    private Boolean escalated;

    /** 处理进度：最近一次流转动作 */
    private String lastAction;

    /** 处理进度：最近一次说明 */
    private String lastRemark;

    private LocalDateTime lastLogAt;

    /** 流转日志条数 */
    private Integer logCount;

    /** 状态最近变更时间（CARD，滞留天数起算点） */
    private LocalDateTime updatedAt;

    /** 创建人工号（CARD，mineOnly 过滤与"与我相关"判定） */
    private String createdBy;

    /** 下次跟进提醒时间（CARD） */
    private LocalDateTime nextFollowupAt;

    /** 进行中的协同申请数（CARD） */
    private Integer coopCount;

    /** 指标当前值（METRIC） */
    private java.math.BigDecimal metricValue;

    /** 指标目标值（METRIC） */
    private java.math.BigDecimal metricTarget;

    /** 快照期（METRIC，yyyy-MM） */
    private String period;

    public String getType() {
        return type;
    }

    public void setType(String type) {
        this.type = type;
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getBizKey() {
        return bizKey;
    }

    public void setBizKey(String bizKey) {
        this.bizKey = bizKey;
    }

    public Long getBoardId() {
        return boardId;
    }

    public void setBoardId(Long boardId) {
        this.boardId = boardId;
    }

    public String getBoardName() {
        return boardName;
    }

    public void setBoardName(String boardName) {
        this.boardName = boardName;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getSeverity() {
        return severity;
    }

    public void setSeverity(String severity) {
        this.severity = severity;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getReason() {
        return reason;
    }

    public void setReason(String reason) {
        this.reason = reason;
    }

    public String getBizType() {
        return bizType;
    }

    public void setBizType(String bizType) {
        this.bizType = bizType;
    }

    public String getBizNo() {
        return bizNo;
    }

    public void setBizNo(String bizNo) {
        this.bizNo = bizNo;
    }

    public Long getOwnerId() {
        return ownerId;
    }

    public void setOwnerId(Long ownerId) {
        this.ownerId = ownerId;
    }

    public String getOwnerName() {
        return ownerName;
    }

    public void setOwnerName(String ownerName) {
        this.ownerName = ownerName;
    }

    public Long getOwnerDeptId() {
        return ownerDeptId;
    }

    public void setOwnerDeptId(Long ownerDeptId) {
        this.ownerDeptId = ownerDeptId;
    }

    public LocalDate getPromiseDate() {
        return promiseDate;
    }

    public void setPromiseDate(LocalDate promiseDate) {
        this.promiseDate = promiseDate;
    }

    public Integer getOverdueDays() {
        return overdueDays;
    }

    public void setOverdueDays(Integer overdueDays) {
        this.overdueDays = overdueDays;
    }

    public Integer getStaleDays() {
        return staleDays;
    }

    public void setStaleDays(Integer staleDays) {
        this.staleDays = staleDays;
    }

    public Boolean getEscalated() {
        return escalated;
    }

    public void setEscalated(Boolean escalated) {
        this.escalated = escalated;
    }

    public String getLastAction() {
        return lastAction;
    }

    public void setLastAction(String lastAction) {
        this.lastAction = lastAction;
    }

    public String getLastRemark() {
        return lastRemark;
    }

    public void setLastRemark(String lastRemark) {
        this.lastRemark = lastRemark;
    }

    public LocalDateTime getLastLogAt() {
        return lastLogAt;
    }

    public void setLastLogAt(LocalDateTime lastLogAt) {
        this.lastLogAt = lastLogAt;
    }

    public Integer getLogCount() {
        return logCount;
    }

    public void setLogCount(Integer logCount) {
        this.logCount = logCount;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(LocalDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }

    public String getCreatedBy() {
        return createdBy;
    }

    public void setCreatedBy(String createdBy) {
        this.createdBy = createdBy;
    }

    public LocalDateTime getNextFollowupAt() {
        return nextFollowupAt;
    }

    public void setNextFollowupAt(LocalDateTime nextFollowupAt) {
        this.nextFollowupAt = nextFollowupAt;
    }

    public Integer getCoopCount() {
        return coopCount;
    }

    public void setCoopCount(Integer coopCount) {
        this.coopCount = coopCount;
    }

    public java.math.BigDecimal getMetricValue() {
        return metricValue;
    }

    public void setMetricValue(java.math.BigDecimal metricValue) {
        this.metricValue = metricValue;
    }

    public java.math.BigDecimal getMetricTarget() {
        return metricTarget;
    }

    public void setMetricTarget(java.math.BigDecimal metricTarget) {
        this.metricTarget = metricTarget;
    }

    public String getPeriod() {
        return period;
    }

    public void setPeriod(String period) {
        this.period = period;
    }
}
