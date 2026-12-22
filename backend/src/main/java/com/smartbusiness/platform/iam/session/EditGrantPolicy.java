package com.smartbusiness.platform.iam.session;

import java.time.Instant;
import java.util.UUID;

/** 管理员按用户配置的编辑授权策略：验证码式编辑密码、授权截止时间，以及本次解锁的持久到期时间。 */
public record EditGrantPolicy(UUID userId, String codeHash, Instant grantExpiresAt, Instant grantedUntil) {

    public boolean usesDedicatedCode() {
        return codeHash != null && !codeHash.isBlank();
    }
}
