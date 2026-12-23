package com.smartbusiness.platform.iam.admin;

import java.util.Set;

public record CreateManagedUser(String username, String displayName, Set<String> permissions) {
}
