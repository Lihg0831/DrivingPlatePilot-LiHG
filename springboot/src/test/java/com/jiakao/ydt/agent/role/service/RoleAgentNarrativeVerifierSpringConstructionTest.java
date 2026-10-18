package com.jiakao.ydt.agent.role.service;

import org.junit.jupiter.api.Test;
import org.springframework.core.annotation.AnnotationUtils;
import org.springframework.stereotype.Component;

import static org.assertj.core.api.Assertions.assertThat;

class RoleAgentNarrativeVerifierSpringConstructionTest {

    @Test
    void springCanConstructTheNarrativeVerifier() {
        assertThat(AnnotationUtils.findAnnotation(RoleAgentNarrativeVerifier.class, Component.class))
                .as("the runtime verifier must be discoverable by component scanning")
                .isNotNull();
    }
}
