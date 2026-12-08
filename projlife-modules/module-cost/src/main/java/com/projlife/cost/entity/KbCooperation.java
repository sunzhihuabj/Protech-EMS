package com.projlife.cost.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.projlife.common.entity.BaseEntity;

import java.time.LocalDateTime;

/**
 * T-KB-08 kb_cooperation 跨部门协同申请（R45）。
 * 发起（红灯卡上向目标部门发起）→ 受理/婉拒状态机；目标部门全员收站内通知，
 * 任一持 kb:card:manage 者可代表部门受理。删除/状态变更均走卡片流转日志留痕。
 */
@TableName("kb_cooperation")
public class KbCooperation extends BaseEntity {

    /** 关联红灯卡 */
    private Long cardId;

    /** 发起方部门 */
    private Long fromDeptId;

    /** 目标部门 */
    private Long toDeptId;

    /** SUPPORT 协助 / RESOURCE 资源 / DECISION 决策 */
    private String requestType;

    /** 申请说明 */
    private String message;

    /** PENDING 待响应 / ACCEPTED 已受理 / REJECTED 已婉拒 */
    private String status;

    /** 回执说明 */
    private String respondMessage;

    /** 处理人 */
    private Long respondedBy;

    /** 处理时间 */
    private LocalDateTime respondedAt;

    public Long getCardId() {
        return cardId;
    }

    public void setCardId(Long cardId) {
        this.cardId = cardId;
    }

    public Long getFromDeptId() {
        return fromDeptId;
    }

    public void setFromDeptId(Long fromDeptId) {
        this.fromDeptId = fromDeptId;
    }

    public Long getToDeptId() {
        return toDeptId;
    }

    public void setToDeptId(Long toDeptId) {
        this.toDeptId = toDeptId;
    }

    public String getRequestType() {
        return requestType;
    }

    public void setRequestType(String requestType) {
        this.requestType = requestType;
    }

    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getRespondMessage() {
        return respondMessage;
    }

    public void setRespondMessage(String respondMessage) {
        this.respondMessage = respondMessage;
    }

    public Long getRespondedBy() {
        return respondedBy;
    }

    public void setRespondedBy(Long respondedBy) {
        this.respondedBy = respondedBy;
    }

    public LocalDateTime getRespondedAt() {
        return respondedAt;
    }

    public void setRespondedAt(LocalDateTime respondedAt) {
        this.respondedAt = respondedAt;
    }
}
