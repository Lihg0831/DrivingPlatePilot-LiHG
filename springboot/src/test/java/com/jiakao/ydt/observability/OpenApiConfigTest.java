package com.jiakao.ydt.observability;

import io.swagger.v3.oas.models.OpenAPI;
import org.junit.jupiter.api.Test;
import org.springdoc.core.models.GroupedOpenApi;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

class OpenApiConfigTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(OpenApiConfig.class);

    @Test
    void registersOpenApiAndAllFiveGroupedEndpointsByDefault() {
        runner.run(context -> {
            assertThat(context).hasSingleBean(OpenAPI.class);
            assertThat(context.getBeansOfType(GroupedOpenApi.class)).hasSize(5);
            assertThat(context.getBeansOfType(GroupedOpenApi.class).values())
                    .extracting(GroupedOpenApi::getGroup)
                    .containsExactlyInAnyOrder(
                            "01-public-auth",
                            "02-ai-copilot",
                            "03-teaching-exam-im",
                            "04-billing-payments",
                            "05-admin-governance");
        });
    }

    @Test
    void backsOffWhenSpringdocApiDocsDisabled() {
        runner.withPropertyValues("springdoc.api-docs.enabled=false")
                .run(context -> {
                    assertThat(context).doesNotHaveBean(OpenAPI.class);
                    assertThat(context.getBeansOfType(GroupedOpenApi.class)).isEmpty();
                });
    }
}
