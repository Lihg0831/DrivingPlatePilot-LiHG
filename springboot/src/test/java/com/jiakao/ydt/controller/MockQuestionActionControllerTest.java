package com.jiakao.ydt.controller;

import com.jiakao.ydt.dto.MockQuestionActionRequest;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PutMapping;

import java.lang.annotation.Annotation;
import java.lang.reflect.Method;

import static org.assertj.core.api.Assertions.assertThat;

class MockQuestionActionControllerTest {
    @Test
    void actionsEndpointIsStudentOnlyAndValidated() throws Exception {
        Method method = MockExamController.class.getMethod("updateAction", MockQuestionActionRequest.class);
        assertThat(method.getAnnotation(PutMapping.class).value()).containsExactly("/actions");
        assertThat(method.getAnnotation(PreAuthorize.class).value()).isEqualTo("hasRole('STUDENT')");
        assertThat(method.getParameterAnnotations()[0]).anyMatch(a -> a.annotationType().equals(jakarta.validation.Valid.class));
    }
}
