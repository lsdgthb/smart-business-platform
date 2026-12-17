package com.smartbusiness.platform.iam.auth;

import java.util.Optional;

/** Extension point for a future OIDC adapter. No OIDC provider is enabled by this application. */
public interface OidcIdentityProvider {
    Optional<OidcIdentity> resolve(String issuer, String subject);

    record OidcIdentity(String issuer, String subject, String displayName) {
    }
}
