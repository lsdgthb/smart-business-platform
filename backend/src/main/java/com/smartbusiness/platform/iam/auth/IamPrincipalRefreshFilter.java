package com.smartbusiness.platform.iam.auth;

import java.io.IOException;

import com.smartbusiness.platform.iam.IamUserRepository;
import com.smartbusiness.platform.security.SecurityProblemResponder;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Rehydrates a cookie-session principal from IAM storage after session loading and before route
 * authorization. Permission and data-scope revocation therefore take effect on the next request.
 */
public final class IamPrincipalRefreshFilter extends OncePerRequestFilter {

    private final IamUserRepository userRepository;
    private final SecurityProblemResponder problemResponder;

    public IamPrincipalRefreshFilter(IamUserRepository userRepository, SecurityProblemResponder problemResponder) {
        this.userRepository = userRepository;
        this.problemResponder = problemResponder;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.isAuthenticated()
                && authentication.getPrincipal() instanceof IamPrincipal currentPrincipal) {
            IamPrincipal refreshedPrincipal = userRepository.findActivePrincipalById(currentPrincipal.userId()).orElse(null);
            if (refreshedPrincipal == null) {
                invalidateSession(request);
                SecurityContextHolder.clearContext();
                problemResponder.authenticationRequired(request, response);
                return;
            }
            UsernamePasswordAuthenticationToken refreshedAuthentication = UsernamePasswordAuthenticationToken.authenticated(
                    refreshedPrincipal, null, refreshedPrincipal.getAuthorities());
            refreshedAuthentication.setDetails(authentication.getDetails());
            SecurityContextHolder.getContext().setAuthentication(refreshedAuthentication);
        }
        filterChain.doFilter(request, response);
    }

    private void invalidateSession(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session != null) {
            session.invalidate();
        }
    }
}
