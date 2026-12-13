package com.jiakao.ydt.agent.sse;

import com.jiakao.ydt.common.exception.BusinessException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgentRunEventHubTest {

    private final List<AgentRunEventHub> hubsToClose = new ArrayList<>();
    private final List<ScheduledExecutorService> schedulersToClose = new ArrayList<>();

    @AfterEach
    void tearDown() {
        for (AgentRunEventHub hub : hubsToClose) {
            hub.shutdown();
        }
        for (ScheduledExecutorService scheduler : schedulersToClose) {
            scheduler.shutdownNow();
        }
    }

    @Test
    void monotonicSequenceAcrossLifecycleEventsAndEvictionOnComplete() {
        List<RecordingEmitter> emitters = new CopyOnWriteArrayList<>();
        AgentRunEventHub hub = createHub(16, 4, timeout -> {
            RecordingEmitter emitter = new RecordingEmitter(timeout);
            emitters.add(emitter);
            return emitter;
        });

        hub.subscribe(101L, 10L, "STUDENT", "RUNNING", false, 0L, "student_driving_graph", null);
        assertThat(hub.activeConnectionCount()).isEqualTo(1);

        hub.publishAccepted(101L, "STUDENT", "student_driving_graph");
        hub.publishStageProgress(101L, "STUDENT", "student_driving_graph",
                AgentRunSseEvent.STAGE_COLLECTING_FACTS, "deterministic_facts", null);
        hub.publishAuthorStarted(101L, "STUDENT", "student_driving_graph", "study_plan_author");
        hub.publishStageProgress(101L, "STUDENT", "student_driving_graph",
                AgentRunSseEvent.STAGE_VERIFYING, "study_plan_author", null);
        hub.publishCompleted(101L, "STUDENT", "student_driving_graph", "SUCCEEDED", false, 1234L);

        RecordingEmitter emitter = emitters.get(0);
        assertThat(emitter.completed.get()).isTrue();
        assertThat(emitter.frames).hasSize(5);
        assertThat(emitter.frames.stream().map(CapturedFrame::event).toList())
                .containsExactly(
                        AgentRunSseEvent.EVENT_RUN_ACCEPTED,
                        AgentRunSseEvent.EVENT_STAGE_PROGRESS,
                        AgentRunSseEvent.EVENT_AUTHOR_STARTED,
                        AgentRunSseEvent.EVENT_STAGE_PROGRESS,
                        AgentRunSseEvent.EVENT_RUN_COMPLETED);
        assertThat(emitter.frames.stream().map(f -> ((Number) f.data().get("seq")).longValue()).toList())
                .containsExactly(1L, 2L, 3L, 4L, 5L);

        Map<String, Object> terminal = emitter.frames.get(4).data();
        assertThat(terminal.get("status")).isEqualTo("SUCCEEDED");
        assertThat(terminal.get("degraded")).isEqualTo(false);
        assertThat(((Number) terminal.get("durationMs")).longValue()).isEqualTo(1234L);

        assertThat(hub.activeConnectionCount()).isZero();
        assertThat(hub.trackedRunCount()).isZero();
    }

    @Test
    void nonAdminPayloadsContainOnlyPlainChineseLabelsAndZeroInternalIdentifiers() {
        List<RecordingEmitter> emitters = new CopyOnWriteArrayList<>();
        AgentRunEventHub hub = createHub(16, 4, timeout -> {
            RecordingEmitter emitter = new RecordingEmitter(timeout);
            emitters.add(emitter);
            return emitter;
        });

        // STUDENT
        hub.subscribe(201L, 1L, "STUDENT", "RUNNING", false, 0L, "student_driving_graph", null);
        hub.publishAccepted(201L, "STUDENT", "student_driving_graph");
        hub.publishStageProgress(201L, "STUDENT", "student_driving_graph",
                AgentRunSseEvent.STAGE_COLLECTING_FACTS, "student_profile_expert", null);
        hub.publishStageProgress(201L, "STUDENT", "student_driving_graph",
                AgentRunSseEvent.STAGE_KNOWLEDGE_SEARCH, "driving_knowledge_tool", null);
        hub.publishAuthorStarted(201L, "STUDENT", "student_driving_graph", "study_plan_author");
        hub.publishStageProgress(201L, "STUDENT", "student_driving_graph",
                AgentRunSseEvent.STAGE_VERIFYING, "study_plan_author", null);
        hub.publishCompleted(201L, "STUDENT", "student_driving_graph", "SUCCEEDED", false, 900L);

        // COACH
        hub.subscribe(202L, 2L, "COACH", "RUNNING", false, 0L, "coach_teaching_graph", null);
        hub.publishAccepted(202L, "COACH", "coach_teaching_graph");
        hub.publishStageProgress(202L, "COACH", "coach_teaching_graph",
                AgentRunSseEvent.STAGE_COLLECTING_FACTS, "coach_roster_expert", null);
        hub.publishStageProgress(202L, "COACH", "coach_teaching_graph",
                AgentRunSseEvent.STAGE_KNOWLEDGE_SEARCH, "rag_search", null);
        hub.publishAuthorStarted(202L, "COACH", "coach_teaching_graph", "teaching_plan_author");
        hub.publishCompleted(202L, "COACH", "coach_teaching_graph", "DEGRADED", true, 1500L);

        // SCHOOL
        hub.subscribe(203L, 3L, "SCHOOL", "RUNNING", false, 0L, "school_operation_graph", null);
        hub.publishAccepted(203L, "SCHOOL", "school_operation_graph");
        hub.publishStageProgress(203L, "SCHOOL", "school_operation_graph",
                AgentRunSseEvent.STAGE_COLLECTING_FACTS, "school_load_expert", null);
        hub.publishAuthorStarted(203L, "SCHOOL", "school_operation_graph", "school_ops_author");
        hub.publishFailed(203L, "SCHOOL", "school_operation_graph",
                "coach_roster_expert failed: SELECT * FROM sys_user Bearer eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxIn0.abc");

        List<String> forbiddenTokens = List.of(
                "student_profile_expert", "study_plan_author", "student_driving_graph",
                "coach_roster_expert", "teaching_plan_author", "coach_teaching_graph",
                "school_load_expert", "school_ops_author", "school_operation_graph",
                "driving_knowledge_tool", "SELECT", "sys_user", "eyJhbGciOiJIUzI1NiJ9");

        for (RecordingEmitter emitter : emitters) {
            for (CapturedFrame frame : emitter.frames) {
                Map<String, Object> data = frame.data();
                assertThat(data).doesNotContainKeys("node", "graphId");
                String serialized = data.toString();
                for (String forbidden : forbiddenTokens) {
                    assertThat(serialized).doesNotContain(forbidden);
                }
                assertThat(String.valueOf(data.get("label"))).matches(".*[\\u4e00-\\u9fff].*");
            }
        }

        // Verify expected plain Chinese labels per role
        assertThat(emitters.get(0).frames.stream().map(f -> String.valueOf(f.data().get("label"))).toList())
                .containsExactly(
                        "已受理本次分析请求",
                        "正在整理练习与错题记录",
                        "正在检索相关交规要点",
                        "正在生成个性化练习建议",
                        "正在核验数据与建议",
                        "分析已完成");
        assertThat(emitters.get(1).frames.stream().map(f -> String.valueOf(f.data().get("label"))).toList())
                .containsExactly(
                        "已受理本次分析请求",
                        "正在核对重点关注名单与训练数据",
                        "正在检索备考交规要点",
                        "正在生成带教分析建议",
                        "分析已完成");
        assertThat(emitters.get(2).frames.stream().map(f -> String.valueOf(f.data().get("label"))).toList())
                .containsExactly(
                        "已受理本次分析请求",
                        "正在汇总驾校经营与负载数据",
                        "正在生成驾校运营概览",
                        "本次分析未能完成");
    }

    @Test
    void adminPayloadsIncludeSafeMetadataWhileRedactingSecretsAndSql() {
        List<RecordingEmitter> emitters = new CopyOnWriteArrayList<>();
        AgentRunEventHub hub = createHub(16, 4, timeout -> {
            RecordingEmitter emitter = new RecordingEmitter(timeout);
            emitters.add(emitter);
            return emitter;
        });

        hub.subscribe(301L, 99L, "ADMIN", "RUNNING", false, 0L, "admin_governance_graph", null);
        hub.publishAccepted(301L, "ADMIN", "admin_governance_graph");
        hub.publishStageProgress(301L, "ADMIN", "admin_governance_graph",
                AgentRunSseEvent.STAGE_COLLECTING_FACTS, "deterministic_facts", 210L);
        hub.publishAuthorStarted(301L, "ADMIN", "admin_governance_graph", "governance_author");
        hub.publishFailed(301L, "ADMIN", "admin_governance_graph",
                "上游异常 sk-secretkey998877 SELECT * FROM biz_ai_agent_run eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxIn0.sig");

        RecordingEmitter emitter = emitters.get(0);
        assertThat(emitter.frames).hasSize(4);

        Map<String, Object> collect = emitter.frames.get(1).data();
        assertThat(collect.get("graphId")).isEqualTo("admin_governance_graph");
        assertThat(collect.get("node")).isEqualTo("deterministic_facts");
        assertThat(collect.get("label")).isEqualTo("正在汇总平台运行与治理指标");
        assertThat(((Number) collect.get("durationMs")).longValue()).isEqualTo(210L);

        Map<String, Object> author = emitter.frames.get(2).data();
        assertThat(author.get("node")).isEqualTo("governance_author");
        assertThat(author.get("label")).isEqualTo("正在生成平台经营概览");

        Map<String, Object> failed = emitter.frames.get(3).data();
        String msg = String.valueOf(failed.get("message"));
        assertThat(msg)
                .doesNotContain("sk-secretkey998877")
                .doesNotContain("SELECT * FROM")
                .doesNotContain("biz_ai_agent_run")
                .doesNotContain("eyJhbGciOiJIUzI1NiJ9")
                .contains("[已隐藏]");
    }

    @Test
    void lateSubscriptionToAlreadyTerminalRunImmediatelyEmitsTerminalEventAndCompletes() {
        List<RecordingEmitter> emitters = new CopyOnWriteArrayList<>();
        AgentRunEventHub hub = createHub(16, 4, timeout -> {
            RecordingEmitter emitter = new RecordingEmitter(timeout);
            emitters.add(emitter);
            return emitter;
        });

        hub.subscribe(401L, 10L, "STUDENT", "SUCCEEDED", false, 2450L, "student_driving_graph", null);
        hub.subscribe(402L, 10L, "COACH", "DEGRADED", true, 3100L, "coach_teaching_graph", null);
        hub.subscribe(403L, 10L, "SCHOOL", "FAILED", false, 800L, "school_operation_graph", "Agent 执行超时");

        assertThat(hub.activeConnectionCount()).isZero();
        assertThat(emitters).hasSize(3);

        assertThat(emitters.get(0).completed.get()).isTrue();
        assertThat(emitters.get(0).frames).hasSize(1);
        assertThat(emitters.get(0).frames.get(0).event()).isEqualTo(AgentRunSseEvent.EVENT_RUN_COMPLETED);
        assertThat(emitters.get(0).frames.get(0).data())
                .doesNotContainKeys("node", "graphId")
                .containsEntry("status", "SUCCEEDED")
                .containsEntry("degraded", false);

        assertThat(emitters.get(1).completed.get()).isTrue();
        assertThat(emitters.get(1).frames.get(0).event()).isEqualTo(AgentRunSseEvent.EVENT_RUN_COMPLETED);
        assertThat(emitters.get(1).frames.get(0).data())
                .containsEntry("status", "DEGRADED")
                .containsEntry("degraded", true);

        assertThat(emitters.get(2).completed.get()).isTrue();
        assertThat(emitters.get(2).frames.get(0).event()).isEqualTo(AgentRunSseEvent.EVENT_RUN_FAILED);
        assertThat(emitters.get(2).frames.get(0).data())
                .doesNotContainKeys("node", "graphId")
                .containsEntry("status", "FAILED")
                .containsEntry("label", "本次分析未能完成");
    }

    @Test
    void lateSubscriptionToActiveRunReplaysBufferedEventsRoleProjected() {
        List<RecordingEmitter> emitters = new CopyOnWriteArrayList<>();
        AgentRunEventHub hub = createHub(16, 4, timeout -> {
            RecordingEmitter emitter = new RecordingEmitter(timeout);
            emitters.add(emitter);
            return emitter;
        });

        hub.publishAccepted(501L, "COACH", "coach_teaching_graph");
        hub.publishStageProgress(501L, "COACH", "coach_teaching_graph",
                AgentRunSseEvent.STAGE_COLLECTING_FACTS, "coach_roster_expert", null);

        hub.subscribe(501L, 20L, "COACH", "RUNNING", false, 0L, "coach_teaching_graph", null);
        hub.publishCompleted(501L, "COACH", "coach_teaching_graph", "SUCCEEDED", false, 1800L);

        RecordingEmitter emitter = emitters.get(0);
        assertThat(emitter.frames).hasSize(3);
        assertThat(emitter.frames.stream().map(f -> ((Number) f.data().get("seq")).longValue()).toList())
                .containsExactly(1L, 2L, 3L);
        assertThat(emitter.frames).allSatisfy(f -> assertThat(f.data()).doesNotContainKeys("node", "graphId"));
        assertThat(emitter.completed.get()).isTrue();
        assertThat(hub.activeConnectionCount()).isZero();
    }

    @Test
    void perUserAndGlobalConnectionCapsAreEnforcedAndReleasedOnClose() {
        List<RecordingEmitter> emitters = new CopyOnWriteArrayList<>();
        AgentRunEventHub hub = createHub(6, 4, timeout -> {
            RecordingEmitter emitter = new RecordingEmitter(timeout);
            emitters.add(emitter);
            return emitter;
        });

        for (long i = 1; i <= 4; i++) {
            hub.subscribe(600L + i, 1L, "STUDENT", "RUNNING", false, 0L, "student_driving_graph", null);
        }
        assertThat(hub.activeConnectionCount()).isEqualTo(4);

        assertThatThrownBy(() -> hub.subscribe(605L, 1L, "STUDENT", "RUNNING", false, 0L, "student_driving_graph", null))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(503));

        hub.subscribe(611L, 2L, "COACH", "RUNNING", false, 0L, "coach_teaching_graph", null);
        hub.subscribe(612L, 2L, "COACH", "RUNNING", false, 0L, "coach_teaching_graph", null);
        assertThat(hub.activeConnectionCount()).isEqualTo(6);

        // Global cap reached
        assertThatThrownBy(() -> hub.subscribe(620L, 3L, "SCHOOL", "RUNNING", false, 0L, "school_operation_graph", null))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(503));

        // Completing one emitter releases both global and per-user counts
        emitters.get(0).triggerCompletionCallback();
        assertThat(hub.activeConnectionCount()).isEqualTo(5);

        hub.subscribe(621L, 1L, "STUDENT", "RUNNING", false, 0L, "student_driving_graph", null);
        assertThat(hub.activeConnectionCount()).isEqualTo(6);

        // Completing remaining emitters brings activeConnectionCount down to 0
        for (RecordingEmitter emitter : emitters) {
            emitter.triggerCompletionCallback();
        }
        assertThat(hub.activeConnectionCount()).isZero();
    }

    @Test
    void heartbeatEmitsCleanlyAndBrokenEmitterNeverPropagatesExceptions() {
        List<RecordingEmitter> emitters = new CopyOnWriteArrayList<>();
        AgentRunEventHub hub = createHub(16, 4, timeout -> {
            RecordingEmitter emitter = new RecordingEmitter(timeout);
            emitters.add(emitter);
            return emitter;
        });

        hub.subscribe(701L, 7L, "STUDENT", "RUNNING", false, 0L, "student_driving_graph", null);
        hub.sendHeartbeats();

        RecordingEmitter healthy = emitters.get(0);
        assertThat(healthy.frames).hasSize(1);
        assertThat(healthy.frames.get(0).event()).isEqualTo(AgentRunSseEvent.EVENT_HEARTBEAT);
        assertThat(healthy.frames.get(0).data()).containsKey("ts");

        // Now make emitter fail on next send -> publish must swallow exception and evict broken subscriber
        healthy.failOnSend.set(true);
        hub.publishStageProgress(701L, "STUDENT", "student_driving_graph",
                AgentRunSseEvent.STAGE_COLLECTING_FACTS, "deterministic_facts", null);

        assertThat(hub.activeConnectionCount()).isZero();
    }

    private AgentRunEventHub createHub(int maxTotal, int maxPerUser, AgentRunEventHub.EmitterFactory factory) {
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "test-agent-sse-heartbeat");
            t.setDaemon(true);
            return t;
        });
        schedulersToClose.add(scheduler);
        AgentRunEventHub hub = new AgentRunEventHub(
                maxTotal, maxPerUser, 120_000L, 60_000L, scheduler, false, factory);
        hubsToClose.add(hub);
        return hub;
    }

    private record CapturedFrame(String event, Map<String, Object> data) {
    }

    private static final class RecordingEmitter extends SseEmitter {

        private final List<CapturedFrame> frames = new CopyOnWriteArrayList<>();
        private final AtomicBoolean completed = new AtomicBoolean(false);
        private final AtomicBoolean failOnSend = new AtomicBoolean(false);
        private Runnable completionCallback;

        private RecordingEmitter(Long timeout) {
            super(timeout);
        }

        @Override
        public void onCompletion(Runnable callback) {
            this.completionCallback = callback;
            super.onCompletion(callback);
        }

        @Override
        public void send(SseEventBuilder builder) throws IOException {
            if (failOnSend.get()) {
                throw new IOException("client disconnected");
            }
            Set<ResponseBodyEmitter.DataWithMediaType> parts = builder.build();
            String eventName = "message";
            Map<String, Object> payload = new LinkedHashMap<>();
            for (ResponseBodyEmitter.DataWithMediaType part : parts) {
                Object data = part.getData();
                if (data instanceof String s) {
                    for (String line : s.split("\n")) {
                        if (line.startsWith("event:")) {
                            eventName = line.substring("event:".length()).trim();
                        }
                    }
                } else if (data instanceof Map<?, ?> map) {
                    map.forEach((k, v) -> payload.put(String.valueOf(k), v));
                }
            }
            frames.add(new CapturedFrame(eventName, payload));
        }

        @Override
        public void send(Object object, MediaType mediaType) throws IOException {
            if (failOnSend.get()) {
                throw new IOException("client disconnected");
            }
            if (object instanceof Map<?, ?> map) {
                Map<String, Object> copy = new LinkedHashMap<>();
                map.forEach((k, v) -> copy.put(String.valueOf(k), v));
                frames.add(new CapturedFrame("message", copy));
            }
        }

        @Override
        public synchronized void complete() {
            completed.set(true);
            super.complete();
            triggerCompletionCallback();
        }

        void triggerCompletionCallback() {
            Runnable cb = completionCallback;
            if (cb != null) {
                cb.run();
            }
        }
    }
}
