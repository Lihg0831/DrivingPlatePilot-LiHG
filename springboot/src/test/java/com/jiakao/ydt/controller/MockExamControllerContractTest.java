package com.jiakao.ydt.controller;

import com.jiakao.ydt.common.R;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.common.exception.GlobalExceptionHandler;
import com.jiakao.ydt.dto.MockAnswerCheckRequest;
import com.jiakao.ydt.dto.MockAnswerCheckVO;
import com.jiakao.ydt.dto.MockExamResultVO;
import com.jiakao.ydt.dto.MockProgressRequest;
import com.jiakao.ydt.dto.MockProgressVO;
import com.jiakao.ydt.dto.MockQuestionActionRequest;
import com.jiakao.ydt.dto.MockStartRequest;
import com.jiakao.ydt.dto.MockStartResponse;
import com.jiakao.ydt.dto.MockSubmitRequest;
import com.jiakao.ydt.service.MockExamService;
import com.jiakao.ydt.service.UserDisplayService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.lang.annotation.Annotation;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class MockExamControllerContractTest {

    @Test
    void controllerUsesTheMockExamsBasePath() {
        assertThat(MockExamController.class.getAnnotation(RequestMapping.class).value())
                .containsExactly("/mock-exams");
    }

    @Test
    void publicCheckUsesThePublicPathAndDoesNotSupplyAUserId() throws Exception {
        Method method = MockExamController.class.getMethod("publicCheck", MockAnswerCheckRequest.class);
        assertThat(method.getAnnotation(PostMapping.class).value()).containsExactly("/public/check");
        assertThat(hasValidParameter(method, 0)).isTrue();

        MockExamService service = mock(MockExamService.class);
        MockAnswerCheckRequest request = new MockAnswerCheckRequest();
        MockAnswerCheckVO expected = new MockAnswerCheckVO();
        when(service.check(isNull(), same(request))).thenReturn(expected);
        MockExamController controller = new MockExamController(service, mock(UserDisplayService.class));

        R<MockAnswerCheckVO> result = controller.publicCheck(request);

        assertThat(result.getData()).isSameAs(expected);
        verify(service).check(isNull(), same(request));
    }

    @Test
    void publicStartUsesThePublicPathAndDoesNotSupplyAUserId() throws Exception {
        Method method = MockExamController.class.getMethod("publicStart", MockStartRequest.class);
        assertPublicEndpoint(method, "/public/start");

        MockExamService service = mock(MockExamService.class);
        MockStartRequest request = new MockStartRequest();
        MockStartResponse expected = new MockStartResponse();
        when(service.start(isNull(), same(request))).thenReturn(expected);
        MockExamController controller = new MockExamController(service, mock(UserDisplayService.class));

        R<MockStartResponse> result = controller.publicStart(request);

        assertThat(result.getData()).isSameAs(expected);
        verify(service).start(isNull(), same(request));
    }

    @Test
    void publicProgressUsesThePublicPathAndDoesNotSupplyAUserId() throws Exception {
        Method method = MockExamController.class.getMethod("publicProgress", MockProgressRequest.class);
        assertPublicEndpoint(method, "/public/progress");

        MockExamService service = mock(MockExamService.class);
        MockProgressRequest request = new MockProgressRequest();
        MockProgressVO expected = new MockProgressVO();
        when(service.progress(isNull(), same(request))).thenReturn(expected);
        MockExamController controller = new MockExamController(service, mock(UserDisplayService.class));

        R<MockProgressVO> result = controller.publicProgress(request);

        assertThat(result.getData()).isSameAs(expected);
        verify(service).progress(isNull(), same(request));
    }

    @Test
    void publicSubmitUsesGuestSubmissionWithoutCallingTheStudentSubmissionPath() throws Exception {
        Method method = MockExamController.class.getMethod("publicSubmit", MockSubmitRequest.class);
        assertPublicEndpoint(method, "/public/submit");

        MockExamService service = mock(MockExamService.class);
        MockSubmitRequest request = new MockSubmitRequest();
        MockExamResultVO expected = new MockExamResultVO();
        when(service.submitGuest(same(request))).thenReturn(expected);
        MockExamController controller = new MockExamController(service, mock(UserDisplayService.class));

        R<MockExamResultVO> result = controller.publicSubmit(request);

        assertThat(result.getData()).isSameAs(expected);
        verify(service).submitGuest(same(request));
        verify(service, never()).submit(any(), same(request));
    }

    @Test
    void publicCheckDoesNotRequireTheStudentRole() throws Exception {
        Method method = MockExamController.class.getMethod("publicCheck", MockAnswerCheckRequest.class);

        assertThat(method.getAnnotation(PreAuthorize.class)).isNull();
        assertThat(hasRequestBodyParameter(method, 0)).isTrue();
    }

    @Test
    void publicCheckIsIncludedInThePostSecurityAllowlist() throws Exception {
        String securityConfig = Files.readString(resolveSecurityConfigPath());

        assertThat(securityConfig)
                .contains("\"/mock-exams/public/start\"")
                .contains("\"/mock-exams/public/progress\"")
                .contains("\"/mock-exams/public/submit\"")
                .contains("\"/mock-exams/public/check\"");
    }

    @Test
    void servicePersistenceFailureUsesTheStableBusinessErrorEnvelope() throws Exception {
        MockExamService service = mock(MockExamService.class);
        when(service.start(isNull(), any(MockStartRequest.class)))
                .thenThrow(new BusinessException(400, "EXAM_PERSIST_FAILED: 题库查询失败"));
        MockExamController controller = new MockExamController(service, mock(UserDisplayService.class));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        mvc.perform(post("/mock-exams/public/start")
                .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"subject\":1,\"mode\":\"RANDOM\",\"questionCount\":5}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("EXAM_PERSIST_FAILED: 题库查询失败"))
                .andExpect(jsonPath("$.data").doesNotExist());
    }

    private Path resolveSecurityConfigPath() {
        Path directory = Path.of(System.getProperty("user.dir"))
                .toAbsolutePath().normalize();
        while (directory != null) {
            if (Files.isRegularFile(directory.resolve("springboot/pom.xml"))) {
                return directory.resolve("springboot/src/main/java/com/jiakao/ydt/config/SecurityConfig.java");
            }
            directory = directory.getParent();
        }
        throw new AssertionError("Repository root containing springboot/pom.xml was not found");
    }

    @Test
    void studentCheckRequiresStudentRoleAndValidatedRequestBody() throws Exception {
        Method method = MockExamController.class.getMethod("check", MockAnswerCheckRequest.class);

        PostMapping postMapping = method.getAnnotation(PostMapping.class);
        assertThat(postMapping).isNotNull();
        assertThat(postMapping.value()).containsExactly("/check");
        PreAuthorize preAuthorize = method.getAnnotation(PreAuthorize.class);
        assertThat(preAuthorize).isNotNull();
        assertThat(preAuthorize.value()).isEqualTo("hasRole('STUDENT')");
        assertThat(hasValidParameter(method, 0)).isTrue();
        assertThat(hasRequestBodyParameter(method, 0)).isTrue();
    }

    @Test
    void everyStudentMockExamActionRequiresTheStudentRoleAndValidatedBody() throws Exception {
        assertStudentAction("start", MockStartRequest.class, PostMapping.class, "/start");
        assertStudentAction("progress", MockProgressRequest.class, PostMapping.class, "/progress");
        assertStudentAction("submit", MockSubmitRequest.class, PostMapping.class, "/submit");
        assertStudentAction("updateAction", MockQuestionActionRequest.class, PutMapping.class, "/actions");
    }

    @Test
    void answerCheckRequestDeclaresTheRequiredValidationConstraints() throws Exception {
        assertThat(MockAnswerCheckRequest.class.getDeclaredField("sessionId")
                .getAnnotation(NotBlank.class)).isNotNull();
        assertThat(MockAnswerCheckRequest.class.getDeclaredField("subject")
                .getAnnotation(NotNull.class)).isNotNull();
        assertThat(MockAnswerCheckRequest.class.getDeclaredField("questionId")
                .getAnnotation(NotNull.class)).isNotNull();
        assertThat(MockAnswerCheckRequest.class.getDeclaredField("userAnswer")
                .getAnnotation(NotBlank.class)).isNotNull();
    }

    private boolean hasValidParameter(Method method, int index) {
        return Arrays.stream(method.getParameterAnnotations()[index])
                .map(Annotation::annotationType)
                .anyMatch(Valid.class::equals);
    }

    private boolean hasRequestBodyParameter(Method method, int index) {
        return Arrays.stream(method.getParameterAnnotations()[index])
                .map(Annotation::annotationType)
                .anyMatch(RequestBody.class::equals);
    }

    private void assertPublicEndpoint(Method method, String path) {
        PostMapping postMapping = method.getAnnotation(PostMapping.class);
        assertThat(postMapping).isNotNull();
        assertThat(postMapping.value()).containsExactly(path);
        assertThat(method.getAnnotation(PreAuthorize.class)).isNull();
        assertThat(hasValidParameter(method, 0)).isTrue();
        assertThat(hasRequestBodyParameter(method, 0)).isTrue();
    }

    private void assertStudentAction(String name, Class<?> requestType,
                                     Class<? extends Annotation> mappingType, String path) throws Exception {
        Method method = MockExamController.class.getMethod(name, requestType);
        PreAuthorize preAuthorize = method.getAnnotation(PreAuthorize.class);
        assertThat(preAuthorize).isNotNull();
        assertThat(preAuthorize.value()).isEqualTo("hasRole('STUDENT')");
        assertThat(hasValidParameter(method, 0)).isTrue();
        assertThat(hasRequestBodyParameter(method, 0)).isTrue();
        if (mappingType == PostMapping.class) {
            assertThat(method.getAnnotation(PostMapping.class).value()).containsExactly(path);
        } else {
            assertThat(method.getAnnotation(PutMapping.class).value()).containsExactly(path);
        }
    }
}
