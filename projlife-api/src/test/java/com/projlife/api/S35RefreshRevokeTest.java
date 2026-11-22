package com.projlife.api;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.projlife.org.entity.SysUser;
import com.projlife.org.mapper.SysUserMapper;
import com.projlife.org.service.OrgUserDetailsService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * A-1（专家评审 P1）按用户撤销点 E2E：
 * 登出/改密后，撤销点之前签发的 refresh 令牌一律拒绝（原实现仅按 jti 黑名单——
 * 被盗 refresh 7 天有效期内可无限复活）；撤销点之后重新登录签发的令牌正常轮换
 * （rotation 不写撤销点，S31 refreshRotation 语义不受影响）。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("h2")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class S35RefreshRevokeTest {

    @Autowired
    private SysUserMapper userMapper;

    @Autowired
    private OrgUserDetailsService orgUserDetailsService;

    @org.springframework.boot.test.web.server.LocalServerPort
    private int port;



    private static String accessToken;
    private static String refreshToken;
    private static Long userId;

    /** 与 S31 同款：POST 统一走 JDK HttpClient（TestRestTemplate 对 4xx+POST 拿不到响应体） */
    private Map<String, Object> post(String path, String bearer, Object body) {
        try {
            java.net.http.HttpRequest.Builder builder = java.net.http.HttpRequest.newBuilder(
                            java.net.URI.create("http://localhost:" + port + path))
                    .header("Content-Type", "application/json")
                    .POST(java.net.http.HttpRequest.BodyPublishers.ofString(
                            new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(body)));
            if (bearer != null) {
                builder.header("Authorization", "Bearer " + bearer);
            }
            java.net.http.HttpResponse<String> raw = java.net.http.HttpClient.newHttpClient()
                    .send(builder.build(), java.net.http.HttpResponse.BodyHandlers.ofString());
            return new com.fasterxml.jackson.databind.ObjectMapper().readValue(raw.body(), Map.class);
        } catch (Exception ex) {
            throw new IllegalStateException("HTTP 调用失败: " + path, ex);
        }
    }

    /** PUT 端点必须 PUT 方法（A2 初版误用 POST → 405 → 全局处理器包装 9001，诊断探针定位） */
    private Map<String, Object> put(String path, String bearer, Object body) {
        try {
            java.net.http.HttpRequest.Builder builder = java.net.http.HttpRequest.newBuilder(
                            java.net.URI.create("http://localhost:" + port + path))
                    .header("Content-Type", "application/json")
                    .PUT(java.net.http.HttpRequest.BodyPublishers.ofString(
                            new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(body)));
            if (bearer != null) {
                builder.header("Authorization", "Bearer " + bearer);
            }
            java.net.http.HttpResponse<String> raw = java.net.http.HttpClient.newHttpClient()
                    .send(builder.build(), java.net.http.HttpResponse.BodyHandlers.ofString());
            return new com.fasterxml.jackson.databind.ObjectMapper().readValue(raw.body(), Map.class);
        } catch (Exception ex) {
            throw new IllegalStateException("HTTP 调用失败: " + path, ex);
        }
    }

    private int code(Map<String, Object> resp) {
        return ((Number) resp.get("code")).intValue();
    }

    private void loginAs(String username) {
        Map<String, Object> resp = post("/api/v1/auth/login", null,
                Map.of("username", username, "password", "12345678", "client", "web"));
        assertEquals(0, ((Number) resp.get("code")).intValue(), "登录应成功: " + username);
        @SuppressWarnings("unchecked")
        Map<String, Object> data = (Map<String, Object>) resp.get("data");
        accessToken = (String) data.get("accessToken");
        refreshToken = (String) data.get("refreshToken");
        // Long→String 全局序列化（坑册既有项）：双类型防御解析
        Object uidRaw = data.get("userId");
        userId = uidRaw instanceof Number ? ((Number) uidRaw).longValue() : Long.parseLong(String.valueOf(uidRaw));
    }

    /** 撤销点按秒级 iat 同口径 fail-closed 比较，跨用例间隔 ≥1.1s 规避前序用例撤销点误伤 */
    private static void nextSecond() {
        try {
            Thread.sleep(1100);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    @Order(1)
    @DisplayName("A-1 登出后撤销点之前签发的 refresh 令牌被拒（原实现可无限复活）")
    void logoutRevokesRefreshToken() {
        loginAs("biz@demo");

        assertEquals(0, code(post("/api/v1/auth/logout", accessToken, null)), "登出应成功");

        // 登出仅回收当前 access jti 的旧口径下，被盗 refresh 仍可换新——撤销点口径下必须拒绝
        assertEquals(2001, code(post("/api/v1/auth/refresh", null, Map.of("refreshToken", refreshToken))),
                "登出后旧 refresh 令牌应 401/2001（按用户撤销点拒绝）");
    }

    @Test
    @Order(2)
    @DisplayName("A-1 撤销点之后重新登录签发的 refresh 令牌正常轮换（撤销不封号）")
    void reloginAfterLogoutRefreshesNormally() {
        nextSecond();
        loginAs("biz@demo");

        // 撤销点只拦"撤销前"签发的令牌：新登录的 iat 晚于撤销点，rotation 照常
        Map<String, Object> refreshed = post("/api/v1/auth/refresh", null, Map.of("refreshToken", refreshToken));
        assertEquals(0, code(refreshed), "撤销点后新签发的 refresh 令牌应可正常轮换");
    }

    @Test
    @Order(3)
    @DisplayName("A-1 改密后旧 refresh 令牌被拒（旧密码泄露伴随泄露的 refresh 不可复活）")
    void changePasswordRevokesRefreshToken() {
        nextSecond();
        loginAs("biz@demo");

        SysUser before = userMapper.selectById(userId);
        try {
            Map<String, Object> pwdResp = put("/api/v1/auth/me/password", accessToken,
                    Map.of("oldPassword", "12345678", "newPassword", "S35revoke#123"));
            assertEquals(0, code(pwdResp), "改密应成功: " + pwdResp);
            assertEquals(2001, code(post("/api/v1/auth/refresh", null, Map.of("refreshToken", refreshToken))),
                    "改密后旧 refresh 令牌应 401/2001（按用户撤销点拒绝）");
        } finally {
            // 还原种子密码，避免影响其他用例（改密同时清 mustChangePwd、推 pwdUpdatedAt，一并还原）
            userMapper.update(null, new LambdaUpdateWrapper<SysUser>()
                    .eq(SysUser::getId, userId)
                    .set(SysUser::getPasswordHash, before.getPasswordHash())
                    .set(SysUser::getMustChangePwd, before.getMustChangePwd())
                    .set(SysUser::getPwdUpdatedAt, before.getPwdUpdatedAt()));
            orgUserDetailsService.evict(userId);
        }
    }
}
