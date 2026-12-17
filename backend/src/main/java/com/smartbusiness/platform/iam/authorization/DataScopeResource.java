package com.smartbusiness.platform.iam.authorization;

import java.util.UUID;

/** Trusted resource ownership attributes supplied by a server-side domain object or query. */
public record DataScopeResource(UUID departmentId, UUID businessGroupId, UUID ownerId) {
}
