package com.smartbusiness.platform.security;

import java.time.Clock;

import com.smartbusiness.platform.common.api.RequestIdFilter;
import com.smartbusiness.platform.iam.IamProperties;
import com.smartbusiness.platform.iam.IamUserRepository;
import com.smartbusiness.platform.integration.mcp.McpProperties;
import com.smartbusiness.platform.iam.auth.IamPrincipalRefreshFilter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.session.ChangeSessionIdAuthenticationStrategy;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextPersistenceFilter;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.session.web.http.CookieSerializer;
import org.springframework.session.web.http.DefaultCookieSerializer;

/** Cookie-session security with CSRF protection and no bearer or OIDC authentication mechanism. */
@Configuration(proxyBeanMethods = false)
@EnableWebSecurity
@EnableConfigurationProperties({IamProperties.class, McpProperties.class})
public class SecurityConfiguration {

    public SecurityConfiguration(IamProperties properties, Environment environment) {
        CookieSecurityPolicy.assertOverrideIsSafe(properties, environment);
    }

    @Bean
    SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            CookieCsrfTokenRepository csrfTokenRepository,
            SecurityProblemResponder problemResponder,
            SecurityContextRepository securityContextRepository,
            IamUserRepository userRepository) throws Exception {
        http
                .addFilterBefore(new RequestIdFilter(), org.springframework.security.web.context.SecurityContextHolderFilter.class)
                .addFilterAfter(new IamPrincipalRefreshFilter(userRepository, problemResponder),
                        SecurityContextPersistenceFilter.class)
                .csrf(csrf -> csrf.csrfTokenRepository(csrfTokenRepository)
                        .ignoringRequestMatchers("/mcp/v1/business-platform"))
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers("/api/v1/auth/csrf", "/api/v1/auth/login", "/actuator/health", "/actuator/info", "/mcp/v1/business-platform").permitAll()
                        .anyRequest().authenticated())
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint((request, response, exception) -> problemResponder.authenticationRequired(request, response))
                        .accessDeniedHandler((request, response, exception) -> problemResponder.forbidden(request, response)))
                .securityContext(context -> context
                        .securityContextRepository(securityContextRepository)
                        .requireExplicitSave(false))
                .sessionManagement(sessions -> sessions.sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED)
                        .sessionFixation(sessionFixation -> sessionFixation.changeSessionId()))
                .httpBasic(basic -> basic.disable())
                .formLogin(form -> form.disable())
                .logout(logout -> logout.disable());
        return http.build();
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    /** Prevents Spring Boot from creating an implicit development user with a generated password. */
    @Bean
    UserDetailsService noDefaultUserDetailsService() {
        return username -> { throw new UsernameNotFoundException("No implicit user is configured"); };
    }

    @Bean
    SecurityContextRepository securityContextRepository() {
        return new HttpSessionSecurityContextRepository();
    }

    @Bean
    SessionAuthenticationStrategy sessionAuthenticationStrategy() {
        return new ChangeSessionIdAuthenticationStrategy();
    }

    @Bean
    CookieCsrfTokenRepository csrfTokenRepository(IamProperties properties) {
        CookieCsrfTokenRepository repository = CookieCsrfTokenRepository.withHttpOnlyFalse();
        repository.setCookieCustomizer(cookie -> cookie.sameSite("Lax")
                .secure(!properties.getSession().isDevelopmentAllowInsecureCookie()));
        return repository;
    }

    @Bean
    CookieSerializer cookieSerializer(IamProperties properties) {
        DefaultCookieSerializer serializer = new DefaultCookieSerializer();
        serializer.setCookieName("SESSION");
        serializer.setUseHttpOnlyCookie(true);
        serializer.setSameSite("Lax");
        serializer.setUseSecureCookie(!properties.getSession().isDevelopmentAllowInsecureCookie());
        return serializer;
    }

    @Bean
    @ConditionalOnMissingBean(Clock.class)
    Clock securityClock() {
        return Clock.systemUTC();
    }
}
