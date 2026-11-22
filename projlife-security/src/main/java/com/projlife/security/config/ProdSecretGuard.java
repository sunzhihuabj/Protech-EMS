package com.projlife.security.config;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * 生产密钥 fail-fast 校验（专家评审 P1 A-2）。
 * <p>
 * 仅 prod profile 激活：JWT 密钥 / 内部任务共享密钥若仍为已知默认值
 * （dev-only- / change-me- 前缀，即 application.yml/SecurityProperties 的开发兜底值）
 * 或为空，直接抛异常拒绝启动——避免生产带着可猜解密钥上线（16 册 §八 第 14 条：
 * 生产必须经环境变量注入，禁止入库入码）。
 * <p>
 * 用 InitializingBean（等价 @PostConstruct）而非 CommandLineRunner：
 * Bean 初始化阶段即失败，早于 Web 服务器端口绑定，不给默认密钥留监听窗口。
 * SecurityProperties 类内默认值保留（dev/H2 测试需要），由本校验器在 prod 拦截。
 */
@Component
@Profile("prod")
public class ProdSecretGuard implements InitializingBean {

    /** 已知开发兜底密钥前缀（application.yml dev 默认值与 SecurityProperties 类内默认值） */
    private static final String[] FORBIDDEN_PREFIXES = {"dev-only-", "change-me-"};

    private final SecurityProperties securityProps;

    public ProdSecretGuard(SecurityProperties securityProps) {
        this.securityProps = securityProps;
    }

    @Override
    public void afterPropertiesSet() {
        check("projlife.security.jwt-secret（JWT_SECRET）", securityProps.getJwtSecret());
        check("projlife.security.internal-key（PROJLIFE_INTERNAL_KEY）", securityProps.getInternalKey());
    }

    private void check(String name, String value) {
        if (value == null || value.trim().isEmpty()) {
            throw new IllegalStateException("生产启动校验失败（A-2）：" + name + " 未配置——"
                    + "生产密钥必须经环境变量注入（如 PROJLIFE_JWT_SECRET / PROJLIFE_INTERNAL_KEY），禁止使用空值或开发默认值。");
        }
        for (String prefix : FORBIDDEN_PREFIXES) {
            if (value.startsWith(prefix)) {
                throw new IllegalStateException("生产启动校验失败（A-2）：" + name
                        + " 仍为开发默认值（" + prefix + "*）——拒绝启动。"
                        + "请经环境变量注入强随机生产密钥（≥32 字符），禁止入库入码（16 册 §八 第 14 条）。");
            }
        }
    }
}
