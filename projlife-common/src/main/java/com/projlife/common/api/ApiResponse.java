package com.projlife.common.api;

/**
 * 统一响应包（16 册 §4.2）。
 * code=0 成功；4xx/5xx 语义见 ErrorCode；硬卡点统一 HTTP 422 + data.blockCode。
 */
public class ApiResponse<T> {

    private int code;
    private String message;
    private T data;
    private String traceId;

    public ApiResponse() {
    }

    public ApiResponse(int code, String message, T data, String traceId) {
        this.code = code;
        this.message = message;
        this.data = data;
        this.traceId = traceId;
    }

    public static <T> ApiResponse<T> ok(T data) {
        // R32 P2：traceId 契约统一——全站 348 处 ok() 与异常 of() 同源取 MDC（运行态实证 ai/chat traceId=null 后补）
        return new ApiResponse<>(0, "success", data,
                org.slf4j.MDC.get(com.projlife.common.web.TraceIdFilter.MDC_KEY));
    }

    public static ApiResponse<Void> ok() {
        return new ApiResponse<>(0, "success", null,
                org.slf4j.MDC.get(com.projlife.common.web.TraceIdFilter.MDC_KEY));
    }

    public static <T> ApiResponse<T> of(int code, String message, T data) {
        // R32 P2（架构 B3）：traceId 契约修复——异常文案引导用户"提供 traceId"，
        // body 此前恒 null 与 X-Trace-Id 头断裂；此处从 MDC 取同源值填入
        return new ApiResponse<>(code, message, data,
                org.slf4j.MDC.get(com.projlife.common.web.TraceIdFilter.MDC_KEY));
    }

    public boolean isOk() {
        return code == 0;
    }

    public int getCode() {
        return code;
    }

    public void setCode(int code) {
        this.code = code;
    }

    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
    }

    public T getData() {
        return data;
    }

    public void setData(T data) {
        this.data = data;
    }

    public String getTraceId() {
        return traceId;
    }

    public void setTraceId(String traceId) {
        this.traceId = traceId;
    }
}
