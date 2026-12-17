package com.smartbusiness.platform.iam.authorization;

import java.io.Serializable;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * Immutable, server-derived data visibility constraint. It defaults to deny and is never built
 * from client filter values. Domain queries should use {@link #accessPredicate()} together with
 * their own parameterized SQL predicate; domain writes and details should use {@link #allows}.
 */
public final class DataScopeContext implements Serializable {

    public enum Kind { ALL, DEPARTMENT, BUSINESS_GROUP, OWNER, NONE }

    private final boolean all;
    private final Set<UUID> departmentIds;
    private final Set<UUID> businessGroupIds;
    private final Set<UUID> ownerIds;

    private DataScopeContext(boolean all, Set<UUID> departmentIds, Set<UUID> businessGroupIds, Set<UUID> ownerIds) {
        this.all = all;
        this.departmentIds = immutableIds(departmentIds);
        this.businessGroupIds = immutableIds(businessGroupIds);
        this.ownerIds = immutableIds(ownerIds);
    }

    public static DataScopeContext denyAll() {
        return new DataScopeContext(false, Set.of(), Set.of(), Set.of());
    }

    public static DataScopeContext all() {
        return new DataScopeContext(true, Set.of(), Set.of(), Set.of());
    }

    public static DataScopeContext of(
            boolean all,
            Collection<UUID> departmentIds,
            Collection<UUID> businessGroupIds,
            Collection<UUID> ownerIds) {
        return new DataScopeContext(all, Set.copyOf(departmentIds), Set.copyOf(businessGroupIds), Set.copyOf(ownerIds));
    }

    public boolean allows(DataScopeResource resource) {
        Objects.requireNonNull(resource, "resource must not be null");
        return all
                || (resource.departmentId() != null && departmentIds.contains(resource.departmentId()))
                || (resource.businessGroupId() != null && businessGroupIds.contains(resource.businessGroupId()))
                || (resource.ownerId() != null && ownerIds.contains(resource.ownerId()));
    }

    public Predicate<DataScopeResource> accessPredicate() {
        return this::allows;
    }

    public boolean isAll() {
        return all;
    }

    public Set<UUID> departmentIds() {
        return departmentIds;
    }

    public Set<UUID> businessGroupIds() {
        return businessGroupIds;
    }

    public Set<UUID> ownerIds() {
        return ownerIds;
    }

    public Kind summaryKind() {
        if (all) {
            return Kind.ALL;
        }
        if (!departmentIds.isEmpty()) {
            return Kind.DEPARTMENT;
        }
        if (!businessGroupIds.isEmpty()) {
            return Kind.BUSINESS_GROUP;
        }
        if (!ownerIds.isEmpty()) {
            return Kind.OWNER;
        }
        return Kind.NONE;
    }

    private static Set<UUID> immutableIds(Collection<UUID> ids) {
        LinkedHashSet<UUID> copy = new LinkedHashSet<>();
        for (UUID id : ids) {
            copy.add(Objects.requireNonNull(id, "scope identity must not be null"));
        }
        return Set.copyOf(copy);
    }
}
