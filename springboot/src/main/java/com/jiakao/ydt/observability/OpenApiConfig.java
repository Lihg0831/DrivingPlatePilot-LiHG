package com.jiakao.ydt.observability;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springdoc.core.models.GroupedOpenApi;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * SpringDoc OpenAPI 3 分组接口文档配置（受 {@code springdoc.api-docs.enabled} 与 {@code SecurityConfig} 控制）。
 */
@Configuration
@ConditionalOnProperty(prefix = "springdoc.api-docs", name = "enabled", havingValue = "true", matchIfMissing = true)
public class OpenApiConfig {

    private static final String BEARER_SCHEME = "bearerAuth";

    @Bean
    public OpenAPI ydtOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("驾考直通车（驾考一点通）商用 SaaS API")
                        .version("v1.0.0")
                        .description("涵盖公开招考、AI 智能助手、教务约车、IM 通信、学费支付与平台治理 REST API"))
                .components(new Components().addSecuritySchemes(
                        BEARER_SCHEME,
                        new SecurityScheme()
                                .type(SecurityScheme.Type.HTTP)
                                .scheme("bearer")
                                .bearerFormat("JWT")))
                .addSecurityItem(new SecurityRequirement().addList(BEARER_SCHEME));
    }

    @Bean
    public GroupedOpenApi publicAuthGroup() {
        return GroupedOpenApi.builder()
                .group("01-public-auth")
                .pathsToMatch(
                        "/auth/**",
                        "/schools/public/**",
                        "/coaches/public/**",
                        "/packages/public/**",
                        "/reviews/public/**",
                        "/study-plus/**",
                        "/mock-exams/public/**",
                        "/files/public/**")
                .build();
    }

    @Bean
    public GroupedOpenApi aiCopilotGroup() {
        return GroupedOpenApi.builder()
                .group("02-ai-copilot")
                .pathsToMatch("/ai/**")
                .build();
    }

    @Bean
    public GroupedOpenApi teachingExamImGroup() {
        return GroupedOpenApi.builder()
                .group("03-teaching-exam-im")
                .pathsToMatch(
                        "/appointments/**",
                        "/trainings/**",
                        "/exam-registrations/**",
                        "/venues/**",
                        "/coach-schedules/**",
                        "/vehicles/**",
                        "/student-transfers/**",
                        "/chat/**",
                        "/alerts/**",
                        "/feedback/**")
                .build();
    }

    @Bean
    public GroupedOpenApi billingPaymentsGroup() {
        return GroupedOpenApi.builder()
                .group("04-billing-payments")
                .pathsToMatch(
                        "/packages/**",
                        "/tuition-orders/**",
                        "/tuition-bills/**",
                        "/agreements/**",
                        "/payments/**",
                        "/refunds/**",
                        "/school-ledgers/**")
                .build();
    }

    @Bean
    public GroupedOpenApi adminGovernanceGroup() {
        return GroupedOpenApi.builder()
                .group("05-admin-governance")
                .pathsToMatch(
                        "/admin/**",
                        "/users/**",
                        "/schools/**",
                        "/coaches/**",
                        "/questions/**",
                        "/reports/**",
                        "/audit-logs/**",
                        "/content-reports/**")
                .build();
    }
}
