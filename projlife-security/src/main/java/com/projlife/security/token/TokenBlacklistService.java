package com.projlife.security.token;

import com.projlife.common.kv.KeyValStore;
import com.projlife.security.config.SecurityProperties;
import io.jsonwebtoken.Claims;
import org.springframework.stereotype.Service;

import java.util.Date;

/**
 * Token 黑名单（登出/改密后作废，16 册 §7.3）。存 Redis，TTL=剩余有效期。
 * <p>
 * A-1（专家评审 P1）按用户撤销点：refresh 令牌此前仅按 jti 黑名单校验——
 * 被盗 refresh 7 天有效期内可无限复活（rotation 只废"已用过"的令牌）。
 * 现补 uid→revokedAt 撤销点：登出/改密/管理员重置密码时写入当前时刻，
 * refresh 校验时令牌签发时间（iat）不晚于撤销点即拒绝（含 iat 缺失 fail-closed）。
 * 撤销点 TTL = refresh 有效期：此后所有旧 refresh 自然过期，键可安全回收。
 */
@Service
public class TokenBlacklistService {

    private static final String KEY_PREFIX = "token:blacklist:";

    /** 按用户撤销点键：token:uid-revoked:{uid} → 撤销时刻（epoch 毫秒） */
    private static final String USER_REVOKE_PREFIX = "token:uid-revoked:";

    private final KeyValStore store;
    private final SecurityProperties securityProps;

    public TokenBlacklistService(KeyValStore store, SecurityProperties securityProps) {
        this.store = store;
        this.securityProps = securityProps;
    }

    public void revoke(Claims claims) {
        String jti = claims.getId();
        if (jti == null || jti.isEmpty()) {
            return;
        }
        long ttl = Math.max(claims.getExpiration().getTime() - System.currentTimeMillis(), 1000) / 1000;
        store.put(KEY_PREFIX + jti, "1", ttl);
    }

    public boolean isRevoked(Claims claims) {
        String jti = claims.getId();
        return jti != null && store.exists(KEY_PREFIX + jti);
    }

    /** A-1：登出/改密/重置密码时推进该用户的撤销点（uid 级，一次写全量旧 refresh 失效） */
    public void revokeUserTokens(Long userId) {
        if (userId == null) {
            return;
        }
        long ttl = Math.max(securityProps.getRefreshTtlSeconds(), 60);
        store.put(USER_REVOKE_PREFIX + userId, String.valueOf(System.currentTimeMillis()), ttl);
    }

    /**
     * A-1：refresh 令牌是否早于所属用户撤销点签发（iat ≤ 撤销点即已撤销）。
     * iat 为秒级精度（jjwt setIssuedAt 截断到秒），撤销点取整到秒同口径比较——
     * 撤销点所在秒内签发的令牌一律拒绝（fail-closed：宁可让刚重登的会话再登一次，
     * 也不给被盗令牌留存活窗口）；rotation 正常轮换不写撤销点，不受影响。
     */
    public boolean isUserRevoked(Claims claims) {
        if (claims == null) {
            return false;
        }
        Object uid = claims.get("uid");
        if (uid == null) {
            return false;
        }
        String value = store.get(USER_REVOKE_PREFIX + uid);
        if (value == null) {
            return false;
        }
        long revokedAt;
        try {
            revokedAt = Long.parseLong(value);
        } catch (NumberFormatException ex) {
            return false; // 撤销点值损坏不扩大打击面（写入口径受控，理论不达）
        }
        Date issuedAt = claims.getIssuedAt();
        if (issuedAt == null) {
            return true; // 无签发时间无法证明晚于撤销点 → fail-closed
        }
        return issuedAt.getTime() / 1000 <= revokedAt / 1000;
    }
}
