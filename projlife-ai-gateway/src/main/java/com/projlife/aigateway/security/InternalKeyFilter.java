package com.projlife.aigateway.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import javax.servlet.FilterChain;
import javax.servlet.ServletException;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * AI 网关共享密钥门（专家评审 2026-11-22 安全域 B-4：8090 旁路进程零认证 → 全量 X-Internal-Key 校验）。
 *
 * <p>口径与主应用 com.projlife.security.web.InternalKeyFilter 一致（独立实现，本进程不引入
 * projlife-security 模块）：请求必须携带 X-Internal-Key 头且与 projlife.security.internal-key
 * （生产经 PROJLIFE_INTERNAL_KEY 与主应用同值注入）一致，否则 401。
 * 豁免只读探活端点：/ai/v1/health 与 actuator health/info。
 * 常量时间比较防时序侧信道。</p>
 */
@Component
public class InternalKeyFilter extends OncePerRequestFilter {

    /** X-Internal-Key 头名（与主应用 DEPLOYMENT.md 凭据清单第 10 项一致） */
    public static final String HEADER = "X-Internal-Key";

    /** 只读探活豁免（健康检查不应被密钥门拦截，容器探针/面板探测可用） */
    private static final String[] EXEMPT = {"/ai/v1/health", "/actuator/health", "/actuator/info"};

    private final String expectedKey;

    public InternalKeyFilter(@Value("${projlife.security.internal-key:dev-only-internal-key}") String expectedKey) {
        this.expectedKey = expectedKey;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = request.getRequestURI();
        if (!isExempt(path) && !matches(request.getHeader(HEADER))) {
            response.setStatus(401);
            response.setContentType("application/json;charset=UTF-8");
            response.getWriter().write("{\"code\":2001,\"message\":\"内部端点密钥缺失或不匹配\",\"data\":null}");
            return;
        }
        chain.doFilter(request, response);
    }

    private boolean isExempt(String path) {
        if ("/ai/v1/health".equals(path)) {
            return true;
        }
        for (String prefix : new String[]{"/actuator/health", "/actuator/info"}) {
            if (path.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    /** 常量时间比较：SHA-256 摘要后逐字节异或，无短路返回 */
    private boolean matches(String provided) {
        if (provided == null || expectedKey == null || expectedKey.isEmpty()) {
            return false;
        }
        byte[] a = sha256(provided);
        byte[] b = sha256(expectedKey);
        int diff = 0;
        for (int i = 0; i < a.length; i++) {
            diff |= a[i] ^ b[i];
        }
        return diff == 0;
    }

    private byte[] sha256(String s) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }
}
