package com.jiakao.ydt.agent.graph.async;

import com.jiakao.ydt.agent.graph.model.AgentAsyncSubmission;
import com.jiakao.ydt.agent.graph.model.AgentGraphRequest;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/**
 * SPEC-02A FR-2A-10 / §13 / AC-2A-09:
 * Verifies short-window Redis async submission deduplication:
 * - Same user/role/agentType/analysis/period/focus returns existing RUNNING runId with deduplicated=true;
 * - Terminal existing run clears key and allows fresh submission;
 * - Different user or role never shares dedup keys, and raw focus/PII never appears in Redis key;
 * - Redis outage degrades gracefully to no-dedup without blocking submission.
 */
class AgentAsyncSubmitDeduplicatorTest {

    @Test
    void returnsRunningDuplicateForSameFingerprintAndIsolatesDifferentUsers() {
        Map<String, String> store = new HashMap<>();
        StringRedisTemplate redis = inMemoryRedis(store);
        AgentAsyncSubmitDeduplicator dedup = new AgentAsyncSubmitDeduplicator(redis);

        SecurityUser studentA = new SecurityUser(501L, "stuA", "", "STUDENT", 1L, true);
        SecurityUser studentB = new SecurityUser(502L, "stuB", "", "STUDENT", 1L, true);
        AgentGraphRequest req = AgentGraphRequest.forStudent("STUDY_PLAN", "强化交通标志与13800138000", 30, 1, 3)
                .withEntrance("student_driving_graph", "STUDENT_DRIVING");

        // Key must hash focus and never contain raw focus text
        String keyA = dedup.dedupKey(studentA, req);
        String keyB = dedup.dedupKey(studentB, req);
        assertThat(keyA).startsWith("agent:submit:501:STUDENT:STUDENT_DRIVING:");
        assertThat(keyA).doesNotContain("13800138000").doesNotContain("交通标志");
        assertThat(keyA).isNotEqualTo(keyB);

        // First submission: no existing duplicate -> record runId 88
        assertThat(dedup.findRunningDuplicate(studentA, req, id -> true)).isEmpty();
        dedup.recordRunning(studentA, req, 88L, "student_driving_graph");

        // Second submission by same user while run 88 is RUNNING -> returns runId 88 with deduplicated=true
        Optional<AgentAsyncSubmission> dup = dedup.findRunningDuplicate(studentA, req, id -> id == 88L);
        assertThat(dup).isPresent();
        assertThat(dup.get().runId()).isEqualTo(88L);
        assertThat(dup.get().graphId()).isEqualTo("student_driving_graph");
        assertThat(dup.get().deduplicated()).isTrue();

        // Different user NEVER hits studentA's duplicate
        assertThat(dedup.findRunningDuplicate(studentB, req, id -> true)).isEmpty();

        // Once run 88 is terminal -> key is cleared and fresh submit proceeds
        assertThat(dedup.findRunningDuplicate(studentA, req, id -> false)).isEmpty();
        assertThat(store).doesNotContainKey(keyA);
    }

    @Test
    void redisOutageFailsOpenWithoutBlockingMainFlow() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.opsForValue()).thenThrow(new QueryTimeoutException("Redis down"));

        AgentAsyncSubmitDeduplicator dedup = new AgentAsyncSubmitDeduplicator(redis);
        SecurityUser user = new SecurityUser(501L, "stuA", "", "STUDENT", 1L, true);
        AgentGraphRequest req = AgentGraphRequest.forStudent("STUDY_PLAN", "科目一复盘", 30, 1, 3)
                .withEntrance("student_driving_graph", "STUDENT_DRIVING");

        assertThat(dedup.findRunningDuplicate(user, req, id -> true)).isEmpty();
        dedup.recordRunning(user, req, 99L, "student_driving_graph"); // must not throw
    }

    @SuppressWarnings("unchecked")
    private StringRedisTemplate inMemoryRedis(Map<String, String> store) {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        when(ops.get(anyString())).thenAnswer(inv -> store.get(inv.getArgument(0)));
        when(ops.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenAnswer(inv -> {
            String k = inv.getArgument(0);
            String v = inv.getArgument(1);
            if (store.containsKey(k)) {
                return false;
            }
            store.put(k, v);
            return true;
        });
        doAnswer(inv -> {
            store.put(inv.getArgument(0), inv.getArgument(1));
            return null;
        }).when(ops).set(anyString(), anyString(), any(Duration.class));
        when(redis.delete(anyString())).thenAnswer(inv -> store.remove(inv.getArgument(0)) != null);
        return redis;
    }
}
