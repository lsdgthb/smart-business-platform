package com.smartbusiness.platform.iam.auth;

import java.io.Serializable;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import com.smartbusiness.platform.iam.UserId;
import com.smartbusiness.platform.iam.authorization.DataScopeContext;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

/** Session-serializable authenticated subject built exclusively from IAM database records. */
public final class IamPrincipal implements UserDetails, Serializable {

    private final UserId userId;
    private final String username;
    private final String displayName;
    private final String passwordHash;
    private final Set<String> roles;
    private final Set<String> permissions;
    private final DataScopeContext dataScope;
    private final boolean active;

    public IamPrincipal(
            UserId userId,
            String username,
            String displayName,
            String passwordHash,
            Set<String> roles,
            Set<String> permissions,
            DataScopeContext dataScope,
            boolean active) {
        this.userId = Objects.requireNonNull(userId, "userId must not be null");
        this.username = Objects.requireNonNull(username, "username must not be null");
        this.displayName = Objects.requireNonNull(displayName, "displayName must not be null");
        this.passwordHash = Objects.requireNonNull(passwordHash, "passwordHash must not be null");
        this.roles = Set.copyOf(roles);
        this.permissions = Set.copyOf(permissions);
        this.dataScope = Objects.requireNonNull(dataScope, "dataScope must not be null");
        this.active = active;
    }

    public UserId userId() { return userId; }
    public String displayName() { return displayName; }
    public Set<String> roles() { return roles; }
    public Set<String> permissions() { return permissions; }
    public DataScopeContext dataScope() { return dataScope; }
    public boolean hasPermission(String permission) { return permissions.contains(permission); }

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return permissions.stream().map(permission -> new SimpleGrantedAuthority("PERMISSION_" + permission)).toList();
    }

    @Override public String getPassword() { return passwordHash; }
    @Override public String getUsername() { return username; }
    @Override public boolean isEnabled() { return active; }
    @Override public boolean isAccountNonExpired() { return active; }
    @Override public boolean isAccountNonLocked() { return active; }
    @Override public boolean isCredentialsNonExpired() { return active; }
}
