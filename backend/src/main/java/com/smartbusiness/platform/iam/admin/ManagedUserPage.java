package com.smartbusiness.platform.iam.admin;

import java.util.List;

public record ManagedUserPage(
        List<ManagedUser> items,
        int page,
        int pageSize,
        long total,
        boolean hasNext) {

    public ManagedUserPage {
        items = List.copyOf(items);
    }
}
