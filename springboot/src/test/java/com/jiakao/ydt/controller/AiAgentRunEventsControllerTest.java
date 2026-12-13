package com.jiakao.ydt.controller;

import com.fasterxml.jackson.databind.node.NullNode;
import com.jiakao.ydt.agent.sse.AgentRunEventHub;
import com.jiakao.ydt.ai.history.AiAgentRunService;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.common.exception.GlobalExceptionHandler;
import com.jiakao.ydt.config.AiAgentProperties;
import com.jiakao.ydt.dto.aihistory.AiAgentRunDetail;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.lang.reflect.Method;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AiAgentRunEventsControllerTest {

    private AiAgentRunService service;
    private AiAgentProperties properties;
    private AgentRunEventHub eventHub;
    private AiAgentRunController controller;

    @BeforeEach
    void setUp() {
        service = mock(AiAgentRunService.class);
        properties = new AiAgentProperties();
        properties.getGraph().setStreamProgressEnabled(true);
        eventHub = new AgentRunEventHub();
        controller = new AiAgentRunController(service, properties, eventHub);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        eventHub.shutdown();
    }

    @Test
    void authenticatedOwnerReceivesTextEventStreamSseEmitter() throws Exception {
        SecurityUser owner = authenticate(7L, "STUDENT");
        LocalDateTime now = LocalDateTime.now();
        AiAgentRunDetail running = new AiAgentRunDetail(
                91L, "STUDENT_DRIVING", "练习建议", "RUNNING", false,
                NullNode.getInstance(), NullNode.getInstance(), List.of(), null,
                null, null, now, null, 0L, "", "student_driving_graph", null, List.of());
        when(service.detail(owner, 91L)).thenReturn(running);

        SseEmitter emitter = controller.events(91L);

        assertThat(emitter).isNotNull();
        assertThat(eventHub.activeConnectionCount()).isEqualTo(1);
        verify(service).detail(owner, 91L);

        // Also verify HTTP route produces text/event-stream and starts async SSE cleanly
        MockMvc mvc = MockMvcBuilders
                .standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        mvc.perform(get("/ai/agent-runs/91/events")
                        .accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(request().asyncStarted());

        // Endpoint must never expose client-supplied userId/ownerId/roleCode parameters
        assertThat(method("events").getParameterTypes()).containsExactly(Long.class);
    }

    @Test
    void unauthenticatedCallerIsRejectedWithoutOpeningSubscription() {
        SecurityContextHolder.clearContext();

        assertThatThrownBy(() -> controller.events(91L))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException biz = (BusinessException) ex;
                    assertThat(biz.getCode()).isEqualTo(401);
                });

        verifyNoInteractions(service);
        assertThat(eventHub.activeConnectionCount()).isZero();
    }

    @Test
    void nonOwnerIsRejectedWithExistingOwnershipErrorAndZeroEventsLeaked() {
        SecurityUser otherUser = authenticate(99L, "STUDENT");
        when(service.detail(otherUser, 91L))
                .thenThrow(new BusinessException("Agent 运行不存在或无权访问"));

        assertThatThrownBy(() -> controller.events(91L))
                .isInstanceOf(BusinessException.class)
                .hasMessage("Agent 运行不存在或无权访问");

        verify(service).detail(otherUser, 91L);
        assertThat(eventHub.activeConnectionCount()).isZero();
    }

    @Test
    void streamProgressDisabledRejectsCleanlyWith503FallbackMessage() throws Exception {
        properties.getGraph().setStreamProgressEnabled(false);
        authenticate(7L, "STUDENT");

        assertThatThrownBy(() -> controller.events(91L))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException biz = (BusinessException) ex;
                    assertThat(biz.getCode()).isEqualTo(503);
                    assertThat(biz.getMessage()).isEqualTo("实时进度流未开启，请使用轮询查看进度");
                });

        verifyNoInteractions(service);
        assertThat(eventHub.activeConnectionCount()).isZero();

        MockMvc mvc = MockMvcBuilders
                .standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        mvc.perform(get("/ai/agent-runs/91/events"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(503))
                .andExpect(jsonPath("$.message").value("实时进度流未开启，请使用轮询查看进度"));
    }

    private SecurityUser authenticate(long userId, String roleCode) {
        SecurityUser user = new SecurityUser(userId, "user-" + userId, "", roleCode, null, true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
        return user;
    }

    private static Method method(String name) {
        for (Method candidate : AiAgentRunController.class.getDeclaredMethods()) {
            if (candidate.getName().equals(name)) {
                return candidate;
            }
        }
        throw new AssertionError("AiAgentRunController 缺少方法 " + name);
    }
}
