package com.jiakao.ydt.config;

import com.jiakao.ydt.security.JwtAuthFilter;
import jakarta.servlet.DispatcherType;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.annotation.web.configurers.HeadersConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.common.ResultCode;
import com.jiakao.ydt.observability.ApiEnvelopeMetricsFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.List;

/**
 * Spring Security + JWT（无状态）
 */
@Configuration
public class SecurityConfig {

    private final JwtAuthFilter jwtAuthFilter;
    private final ObjectMapper objectMapper;
    private final String corsAllowedOrigins;

    @Autowired(required = false)
    private Environment springEnvironment;

    @Autowired
    public SecurityConfig(
            JwtAuthFilter jwtAuthFilter,
            ObjectMapper objectMapper,
            @Value("${app.cors.allowed-origins:}") String corsAllowedOrigins) {
        this.jwtAuthFilter = jwtAuthFilter;
        this.objectMapper = objectMapper;
        this.corsAllowedOrigins = corsAllowedOrigins == null ? "" : corsAllowedOrigins;
    }

    /** Backwards-compatible constructor for lightweight security tests. */
    public SecurityConfig(JwtAuthFilter jwtAuthFilter, ObjectMapper objectMapper) {
        this(jwtAuthFilter, objectMapper, "");
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public AuthenticationManager authenticationManager(AuthenticationConfiguration configuration) throws Exception {
        return configuration.getAuthenticationManager();
    }

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
                .csrf(AbstractHttpConfigurer::disable)
                .cors(c -> c.configurationSource(corsConfigurationSource()))
                .headers(h -> h
                        .contentTypeOptions(Customizer.withDefaults())
                        .frameOptions(HeadersConfigurer.FrameOptionsConfig::sameOrigin)
                        .cacheControl(Customizer.withDefaults())
                )
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> {
                    auth
                        .dispatcherTypeMatchers(DispatcherType.ASYNC).permitAll()
                        .requestMatchers("/auth/login",
                                "/auth/register/student", "/auth/register/coach", "/auth/register/school").permitAll()
                        .requestMatchers(HttpMethod.GET, "/auth/captcha").permitAll()
                        .requestMatchers(HttpMethod.POST, "/auth/refresh",
                                "/auth/password/reset-code", "/auth/password/reset",
                                "/auth/sms/send", "/auth/login/sms").permitAll()
                        .requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/info").permitAll()
                        .requestMatchers(HttpMethod.GET, "/actuator/prometheus")
                            .access((authentication, context) -> isPrometheusPublic()
                                    ? new org.springframework.security.authorization.AuthorizationDecision(true)
                                    : org.springframework.security.authorization.AuthorityAuthorizationManager.<org.springframework.security.web.access.intercept.RequestAuthorizationContext>hasRole("ADMIN").check(authentication, context))
                        .requestMatchers(HttpMethod.GET, "/v3/api-docs/**", "/v3/api-docs.yaml", "/swagger-ui/**", "/swagger-ui.html")
                            .access((authentication, context) -> isOpenApiPublic()
                                    ? new org.springframework.security.authorization.AuthorizationDecision(true)
                                    : org.springframework.security.authorization.AuthorityAuthorizationManager.<org.springframework.security.web.access.intercept.RequestAuthorizationContext>hasRole("ADMIN").check(authentication, context))
                        .requestMatchers(HttpMethod.GET, "/schools/public/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/coaches/public/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/packages/public", "/packages/public/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/reviews/public/stages", "/reviews/public/**").permitAll()
                        .requestMatchers(HttpMethod.POST, "/payments/alipay/notify").permitAll()
                        .requestMatchers(HttpMethod.GET, "/payments/mock-cashier/info").permitAll()
                        .requestMatchers(HttpMethod.POST, "/payments/mock-cashier/confirm").permitAll()
                        .requestMatchers(HttpMethod.GET, "/files/public/**", "/files/private/**").permitAll()
                        .requestMatchers(HttpMethod.POST, "/files/upload", "/files/upload/onboarding").permitAll()
                        .requestMatchers(HttpMethod.POST, "/ocr/recognize").permitAll()
                        .requestMatchers(HttpMethod.GET, "/compliance/documents/current", "/compliance/site-info").permitAll()
                        .requestMatchers("/compliance/admin/**").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.GET, "/ai/chat/suggestions/initial").permitAll()
                        .requestMatchers(HttpMethod.POST, "/mock-exams/public/start", "/mock-exams/public/check", "/mock-exams/public/submit",
                                "/mock-exams/public/progress", "/ai/chat", "/ai/chat/stream",
                                "/ai/exam-tutor/public/stream", "/ai/exam-review/public").permitAll()
                        .requestMatchers(HttpMethod.GET, "/study-plus/catalog", "/study-plus/questions", "/study-plus/offline-pack").permitAll()
                        .requestMatchers(HttpMethod.POST, "/study-plus/mnemonic").permitAll()
                        // Multi-role IM: WS handshake enforces one-time ticket; guest-capable REST endpoints enforce JWT or X-Guest-Token inside ChatIdentityResolver
                        .requestMatchers("/ws/chat").permitAll()
                        .requestMatchers(HttpMethod.POST, "/chat/guest/session", "/chat/ws-ticket",
                                "/chat/conversations/guest-inquiry",
                                "/chat/conversations/*/messages",
                                "/chat/conversations/*/read",
                                "/chat/conversations/*/suggestions",
                                "/chat/messages/*/recall",
                                "/chat/messages/*/reactions/toggle").permitAll()
                        .requestMatchers(HttpMethod.GET, "/chat/conversations",
                                "/chat/conversations/*/messages",
                                "/chat/conversations/*/messages/around/*",
                                "/chat/conversations/*/messages/search").permitAll()
                        .requestMatchers(HttpMethod.PATCH, "/chat/conversations/*/settings").permitAll();
                    if (isSandboxEndpointPermitted()) {
                        auth.requestMatchers("/sandbox/**").permitAll();
                    }
                    auth.anyRequest().authenticated();
                })
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint((req, res, e) -> {
                            req.setAttribute(ApiEnvelopeMetricsFilter.ATTR_R_CODE, ResultCode.UNAUTHORIZED.getCode());
                            res.setStatus(200);
                            res.setContentType("application/json;charset=UTF-8");
                            res.getWriter().write(objectMapper.writeValueAsString(R.fail(ResultCode.UNAUTHORIZED)));
                        })
                        .accessDeniedHandler((req, res, e) -> {
                            req.setAttribute(ApiEnvelopeMetricsFilter.ATTR_R_CODE, ResultCode.FORBIDDEN.getCode());
                            res.setStatus(200);
                            res.setContentType("application/json;charset=UTF-8");
                            res.getWriter().write(objectMapper.writeValueAsString(R.fail(ResultCode.FORBIDDEN)));
                        })
                )
                .addFilterBefore(jwtAuthFilter, UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration cfg = new CorsConfiguration();
        List<String> origins = java.util.Arrays.stream(corsAllowedOrigins.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty() && !"*".equals(s))
                .toList();
        cfg.setAllowedOrigins(origins);
        cfg.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        cfg.setAllowedHeaders(List.of("*"));
        cfg.setExposedHeaders(List.of("Authorization", "X-Trace-Id"));
        cfg.setAllowCredentials(false);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", cfg);
        return source;
    }

    private boolean isSandboxEndpointPermitted() {
        if (springEnvironment == null) {
            return false;
        }
        boolean profileActive = springEnvironment.acceptsProfiles(Profiles.of("dev", "demo"));
        boolean sandboxEnabled = Boolean.TRUE.equals(
                springEnvironment.getProperty("app.sandbox.enabled", Boolean.class, false));
        return profileActive && sandboxEnabled;
    }

    private boolean isPrometheusPublic() {
        return springEnvironment != null && Boolean.TRUE.equals(
                springEnvironment.getProperty("app.observability.prometheus-public", Boolean.class, false));
    }

    private boolean isOpenApiPublic() {
        if (springEnvironment == null) {
            return false;
        }
        boolean docsEnabled = Boolean.TRUE.equals(
                springEnvironment.getProperty("springdoc.api-docs.enabled", Boolean.class, true));
        boolean openapiPublic = Boolean.TRUE.equals(
                springEnvironment.getProperty("app.observability.openapi-public", Boolean.class, false));
        return docsEnabled && openapiPublic;
    }
}
