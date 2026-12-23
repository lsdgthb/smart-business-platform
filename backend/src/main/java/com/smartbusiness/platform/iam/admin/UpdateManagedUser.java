package com.smartbusiness.platform.iam.admin;

import java.util.Set;

public record UpdateManagedUser(String displayName, Set<String> permissions, String version) {
}
