package com.projlife.api;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;

import java.util.Collections;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * S42 主题偏好白名单回归（R42 品牌主题接入）。
 * /auth/me/theme 此前零测试覆盖，白名单正则漏了两类合法输入：
 * ① 密度 "standard"——前端 canonical 值（theme.js DENSITIES / 引擎 DENSITIES），原正则只认旧写法 default，
 *    默认密度下切换主题 → 服务端持久化 400（本地已切、刷新即回弹）；
 * ② 品牌主题键 t15-t20——原正则范围 t1-t14。
 * ③ 新版默认主题键 t21（R43 控制台重设计）——原正则范围 t1-t20；用例收尾的越界键顺延为 t22。
 * 同时钉住安全属性不回退：越界键 / 任意串 / 非法 mode 仍须拒绝（防任意串入库，R21 P0-2.3）。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("h2")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class S42ThemeWhitelistTest {

    @Autowired
    private TestRestTemplate rest;

    // JUnit 5 默认每方法新建实例：跨 @Order 用例状态必须 static（S11/S40/S41 同范式）
    private static String token;

    private void loginAs(String username) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        Map<String, Object> body = Map.of("username", username, "password", "12345678", "client", "web");
        Map<?, ?> resp = rest.postForEntity("/api/v1/auth/login", new HttpEntity<>(body, headers), Map.class).getBody();
        token = (String) ((Map<?, ?>) resp.get("data")).get("accessToken");
    }

    private Map<?, ?> putTheme(String themeCode) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(token);
        return rest.exchange("/api/v1/auth/me/theme", HttpMethod.PUT,
                new HttpEntity<>(Collections.singletonMap("themeCode", themeCode), headers), Map.class).getBody();
    }

    private int code(Map<?, ?> resp) {
        Object code = resp.get("code");
        return code instanceof Number ? ((Number) code).intValue() : 9001;
    }

    @Test
    @Order(1)
    @DisplayName("S42-①：偏好三元带密度 standard 应被接受（前端 canonical 值）")
    void standardDensityAccepted() {
        loginAs("biz@demo");
        Map<?, ?> resp = putTheme("{\"theme\":\"t1\",\"mode\":\"light\",\"density\":\"standard\"}");
        assertEquals(0, code(resp), "density=standard 是前端默认档，不应被拒：" + resp);
    }

    @Test
    @Order(2)
    @DisplayName("S42-②：品牌主题纯键 t15 应被接受")
    void brandPlainKeyAccepted() {
        loginAs("biz@demo");
        Map<?, ?> resp = putTheme("t15");
        assertEquals(0, code(resp), "品牌主题键 t15 应可持久化：" + resp);
    }

    @Test
    @Order(3)
    @DisplayName("S42-③：品牌主题三元 t20 可持久化，/auth/me 原样回读")
    void brandTripleAcceptedAndEchoed() {
        loginAs("biz@demo");
        String pref = "{\"theme\":\"t20\",\"mode\":\"dark\",\"density\":\"compact\"}";
        assertEquals(0, code(putTheme(pref)), "品牌主题三元应可持久化");

        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        Map<?, ?> me = rest.exchange("/api/v1/auth/me", HttpMethod.GET, new HttpEntity<>(headers), Map.class).getBody();
        Object stored = ((Map<?, ?>) me.get("data")).get("themeCode");
        assertEquals(pref, String.valueOf(stored), "/auth/me 应原样回读偏好串");
    }

    @Test
    @Order(4)
    @DisplayName("S42-④：越界键 / 任意串 / 非法 mode 仍被拒绝（安全属性不回退）")
    void outOfRangeAndGarbageRejected() {
        loginAs("biz@demo");
        assertEquals(1001, code(putTheme("t22")), "t22 未注册，应拒（1001）");
        assertEquals(1001, code(putTheme("t1;drop")), "任意串应拒");
        assertEquals(1001, code(putTheme("{\"theme\":\"t20\",\"mode\":\"neon\"}")), "非法 mode 应拒");
    }

    @Test
    @Order(5)
    @DisplayName("S42-⑥：新版默认主题 t21 岩蓝——纯键与偏好三元均可持久化并原样回读（R43）")
    void nextDefaultThemeAcceptedAndEchoed() {
        loginAs("biz@demo");
        assertEquals(0, code(putTheme("t21")), "新版默认主题纯键 t21 应可持久化");
        String pref = "{\"theme\":\"t21\",\"mode\":\"light\",\"density\":\"standard\"}";
        assertEquals(0, code(putTheme(pref)), "t21 偏好三元应可持久化");

        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        Map<?, ?> me = rest.exchange("/api/v1/auth/me", HttpMethod.GET, new HttpEntity<>(headers), Map.class).getBody();
        Object stored = ((Map<?, ?>) me.get("data")).get("themeCode");
        assertEquals(pref, String.valueOf(stored), "/auth/me 应原样回读 t21 偏好串");
        // 系统默认主题随 /auth/me 下发（前端 store.defaultTheme 的数据源）；
        // 测试库由 Flyway 从 V1 跑到 V41：V2 种子是 t1、V41 切到 t21——断言等于 t21 即证明 V41 生效
        assertEquals("t21", String.valueOf(((Map<?, ?>) me.get("data")).get("defaultTheme")),
                "系统默认主题应为 t21（V41）");
    }

    @Test
    @Order(6)
    @DisplayName("S42-⑤：清空偏好跟随默认（用例收尾，还原 biz@demo）")
    void cleanup() {
        loginAs("biz@demo");
        assertEquals(0, code(putTheme("")), "空串=清除个人偏好，应成功");
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        Map<?, ?> me = rest.exchange("/api/v1/auth/me", HttpMethod.GET, new HttpEntity<>(headers), Map.class).getBody();
        Object stored = ((Map<?, ?>) me.get("data")).get("themeCode");
        assertTrue(stored == null || String.valueOf(stored).isEmpty(), "清除后 themeCode 应为空，实际：" + stored);
    }
}
