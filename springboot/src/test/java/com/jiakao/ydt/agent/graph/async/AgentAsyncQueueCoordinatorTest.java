package com.jiakao.ydt.agent.graph.async;

import com.jiakao.ydt.agent.graph.model.AgentGraphRequest;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphExecutionService;
import com.jiakao.ydt.config.AiAgentProperties;
import com.jiakao.ydt.mapper.BizAiAgentRunMapper;
import com.jiakao.ydt.realtime.ScalingProperties;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.jdbc.BadSqlGrammarException;

import java.sql.SQLException;
import java.sql.SQLSyntaxErrorException;
import java.time.Duration;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AgentAsyncQueueCoordinatorTest {

    @Test
    void localCoordinatorHandlesUnknownLeaseColumnsGracefullyAcrossClaimRenewAndRecover() {
        BizAiAgentRunMapper mapper = mock(BizAiAgentRunMapper.class);
        BadSqlGrammarException unknownCol = new BadSqlGrammarException(
                "claimLease",
                "UPDATE biz_ai_agent_run SET lease_owner = ?",
                new SQLSyntaxErrorException("Unknown column 'lease_owner' in 'field list'"));
        when(mapper.claimLease(anyLong(), anyString(), any(), any())).thenThrow(unknownCol);
        when(mapper.recoverExpiredWithoutLeaseColumns(any())).thenReturn(2);

        LocalAgentAsyncQueueCoordinator coordinator = new LocalAgentAsyncQueueCoordinator(mapper);
        assertThat(coordinator.tryAcquireGlobalSlot("t1", 10, Duration.ofSeconds(45))).isTrue();

        coordinator.claimLease(101L, "node-1", Duration.ofSeconds(45));
        // Second call is skipped once leaseColumnsAvailable flips to false
        coordinator.renewLease(101L, "node-1", Duration.ofSeconds(45));
        verify(mapper, never()).renewLease(anyLong(), anyString(), any(), any());

        int recovered = coordinator.recoverExpiredLeases(LocalDateTime.now());
        assertThat(recovered).isEqualTo(2);
        verify(mapper, never()).recoverExpiredLeases(any());
        verify(mapper).recoverExpiredWithoutLeaseColumns(any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void redisCoordinatorEnforcesGlobalSlotsRenewsAndReleasesAndFallsBackOnError() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ZSetOperations<String, String> zset = mock(ZSetOperations.class);
        when(redis.opsForZSet()).thenReturn(zset);
        LocalAgentAsyncQueueCoordinator local = new LocalAgentAsyncQueueCoordinator();

        when(redis.execute(any(RedisScript.class), anyList(), anyString(), anyString(), anyString(), anyString()))
                .thenReturn(1L)
                .thenReturn(0L);

        RedisAgentAsyncQueueCoordinator coordinator = new RedisAgentAsyncQueueCoordinator(redis, local);
        assertThat(coordinator.tryAcquireGlobalSlot("tok-1", 12, Duration.ofSeconds(45))).isTrue();
        assertThat(coordinator.tryAcquireGlobalSlot("tok-2", 12, Duration.ofSeconds(45))).isFalse();

        when(redis.execute(any(RedisScript.class), anyList(), anyString(), anyString())).thenReturn(1L);
        coordinator.renewGlobalSlot("tok-1", Duration.ofSeconds(45));
        coordinator.releaseGlobalSlot("tok-1");
        verify(zset).remove(RedisAgentAsyncQueueCoordinator.SLOTS_KEY, "tok-1");

        // On Redis failure -> enters 30s cooldown and degrades open to local capacity control
        when(redis.execute(any(RedisScript.class), anyList(), anyString(), anyString(), anyString(), anyString()))
                .thenThrow(new RuntimeException("Redis down"));
        assertThat(coordinator.tryAcquireGlobalSlot("tok-3", 12, Duration.ofSeconds(45))).isTrue();
        assertThat(coordinator.isRedisTemporarilyUnavailable()).isTrue();
        assertThat(coordinator.tryAcquireGlobalSlot("tok-4", 12, Duration.ofSeconds(45))).isTrue();
        verify(redis, times(3))
                .execute(any(RedisScript.class), anyList(), anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void executorRejectsBeforePrepareAsyncWhenGlobalSlotIsFullAndReleasesLocalPermit() {
        AgentGraphExecutionService executionService = mock(AgentGraphExecutionService.class);
        AgentAsyncQueueCoordinator fullGlobal = mock(AgentAsyncQueueCoordinator.class);
        when(fullGlobal.tryAcquireGlobalSlot(anyString(), anyInt(), any())).thenReturn(false);

        ScalingProperties scaling = new ScalingProperties();
        scaling.setAgentGlobalMaxConcurrency(4);
        AgentGraphAsyncExecutor executor = new AgentGraphAsyncExecutor(
                executionService, new AiAgentProperties(), null, null, fullGlobal, scaling);
        try {
            SecurityUser student = new SecurityUser(10L, "stu", "", "STUDENT", null, true);
            AgentGraphRequest req = AgentGraphRequest.forStudent("STUDY_PLAN", "科目一", 30, 1, 3);

            assertThatThrownBy(() -> executor.submit(student, req))
                    .isInstanceOf(AgentQueueFullException.class);
            verify(executionService, never()).prepareAsync(any(), any(), any());
            assertThat(executor.availableCapacity()).isEqualTo(executor.totalCapacity());
        } finally {
            executor.shutdown();
        }
    }

    @Test
    void schedulerInvokesRecoverExpiredLeasesAndSwallowsExceptions() {
        AgentAsyncQueueCoordinator coordinator = mock(AgentAsyncQueueCoordinator.class);
        when(coordinator.recoverExpiredLeases(any())).thenReturn(3).thenThrow(new RuntimeException("db timeout"));

        AgentLeaseRecoveryScheduler scheduler = new AgentLeaseRecoveryScheduler(coordinator);
        scheduler.recoverExpiredLeases();
        scheduler.recoverExpiredLeases();

        verify(coordinator, times(2)).recoverExpiredLeases(any());
    }
}
