package com.smartbusiness.platform.iam.session;

import java.time.Instant;
import java.util.UUID;

/** 管理员为单个用户配置的编辑授权策略：随机验证码密码 + 授权截止时间。 */
public record EditGrantPolicy(UUID userId, String codeHash, Instant grantExpiresAt) {

    public boolean usesDedicatedCode() {
        return codeHash != null && !codeHash.isBlank();
    }
}
