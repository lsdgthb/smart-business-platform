package com.smartbusiness.platform.iam.admin;

import java.util.Set;
import java.util.UUID;

/** Password-free user projection returned by the administration API. */
public record ManagedUser(
        UUID id,
        String username,
        String displayName,
        String role,
        Set<String> permissions,
        boolean manageable,
        String version) {

    public ManagedUser {
        permissions = Set.copyOf(permissions);
    }
}
