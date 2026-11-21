package com.projlife.security.web;

import com.projlife.common.context.LoginUser;
import com.projlife.common.context.UserContextHolder;
import com.projlife.common.exception.BizException;
import com.projlife.security.auth.UserDetailsProvider;
import com.projlife.security.jwt.JwtUtil;
import com.projlife.security.token.TokenBlacklistService;
import io.jsonwebtoken.Claims;
import org.slf4j.MDC;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import javax.servlet.FilterChain;
import javax.servlet.ServletException;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Collections;

/**
 * JWT 认证过滤器：解析 Bearer 令牌 → 黑名单校验 → 令牌类型校验（SPRINT-SEC3：仅接受 access）→
 * 实时加载登录用户（角色/权限） → 写入安全上下文。
 */
@Component
public class JwtAuthFilter extends OncePerRequestFilter {

    /** 刷新端点独占 refresh 令牌，跳过 access 类型校验（其余端点一律拒绝 refresh 令牌） */
    private static final String REFRESH_PATH = "/api/v1/auth/refresh";

    private final JwtUtil jwtUtil;
    private final TokenBlacklistService blacklist;
    private final UserDetailsProvider userDetailsProvider;

    public JwtAuthFilter(JwtUtil jwtUtil, TokenBlacklistService blacklist, UserDetailsProvider userDetailsProvider) {
        this.jwtUtil = jwtUtil;
        this.blacklist = blacklist;
        this.userDetailsProvider = userDetailsProvider;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return REFRESH_PATH.equals(request.getRequestURI());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String token = extractToken(request);
        if (token == null) {
            chain.doFilter(request, response);
            return;
        }
        try {
            Claims claims = jwtUtil.parse(token);
            if (blacklist.isRevoked(claims)) {
                throw BizException.of(401, "令牌已失效，请重新登录");
            }
            if (!JwtUtil.TYPE_ACCESS.equals(claims.get("typ"))) {
                // SPRINT-SEC3：refresh 令牌不得当访问令牌使用
                throw BizException.of(401, "令牌类型不正确（应为访问令牌）");
            }
            String uid = (String) claims.get("uid");
            LoginUser user = userDetailsProvider.loadById(Long.valueOf(uid));
            if (user == null) {
                throw BizException.of(401, "账号不存在或已停用");
            }
            UserContextHolder.set(user);
            MDC.put("userId", String.valueOf(user.getUserId()));
            MDC.put("username", user.getRealName() != null ? user.getRealName() : user.getUsername());
            UsernamePasswordAuthenticationToken authentication =
                    new UsernamePasswordAuthenticationToken(user, null, Collections.emptyList());
            SecurityContextHolder.getContext().setAuthentication(authentication);
            if (MDC.get("traceId") == null) {
                MDC.put("traceId", claims.getId());
            }
            chain.doFilter(request, response);
        } catch (BizException ex) {
            response.setStatus(401);
            response.setContentType("application/json;charset=UTF-8");
            response.getWriter().write("{\"code\":2001,\"message\":\"" + ex.getMessage() + "\",\"data\":null}");
        } finally {
            UserContextHolder.clear();
            SecurityContextHolder.clearContext();
            MDC.clear(); // 线程池复用：清 userId/username/traceId/approvalType，防日志上下文跨请求污染
        }
    }

    private String extractToken(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith("Bearer ")) {
            return header.substring(7);
        }
        return null;
    }
}
