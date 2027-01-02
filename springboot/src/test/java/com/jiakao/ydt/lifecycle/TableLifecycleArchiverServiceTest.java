package com.jiakao.ydt.lifecycle;

import com.jiakao.ydt.alert.mapper.BizAlertNotificationMapper;
import com.jiakao.ydt.chat.mapper.BizChatMessageMapper;
import com.jiakao.ydt.mapper.BizAiAgentRunMapper;
import com.jiakao.ydt.mapper.BizMockExamSessionMapper;
import com.jiakao.ydt.mapper.SysRefreshTokenMapper;
import com.jiakao.ydt.realtime.ScalingProperties;
import com.jiakao.ydt.security.audit.AuditLog;
import com.jiakao.ydt.security.audit.AuditLogService;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;

import java.lang.reflect.Method;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TableLifecycleArchiverServiceTest {

    @Test
    void runsBatchLimitedArchiveAndDeleteAcrossAllFiveTables() {
        TableLifecycleProperties props = new TableLifecycleProperties();
        props.setBatchSize(50);
        props.setMaxBatchesPerTable(2);
        props.setBatchPauseMillis(0L);
        props.setArchiveEnabled(true);

        BizAiAgentRunMapper agentMapper = mock(BizAiAgentRunMapper.class);
        BizMockExamSessionMapper mockMapper = mock(BizMockExamSessionMapper.class);
        BizAlertNotificationMapper alertMapper = mock(BizAlertNotificationMapper.class);
        SysRefreshTokenMapper tokenMapper = mock(SysRefreshTokenMapper.class);
        BizChatMessageMapper chatMapper = mock(BizChatMessageMapper.class);

        when(agentMapper.selectLifecycleArchivableIds(any(), eq(50)))
                .thenReturn(List.of(1L, 2L, 3L));
        when(agentMapper.archiveBatchByIds(eq(List.of(1L, 2L, 3L)), any())).thenReturn(3);
        when(agentMapper.deleteBatchByIds(eq(List.of(1L, 2L, 3L)))).thenReturn(3);

        when(mockMapper.selectLifecycleCleanableIds(any(), eq(50))).thenReturn(List.of(10L, 11L));
        when(mockMapper.deleteBatchByIds(eq(List.of(10L, 11L)))).thenReturn(2);

        when(alertMapper.selectLifecycleCleanableIds(any(), eq(50))).thenReturn(List.of(20L));
        when(alertMapper.deleteBatchByIds(eq(List.of(20L)))).thenReturn(1);

        when(tokenMapper.selectExpiredIdsForCleanup(any(), eq(50))).thenReturn(List.of(30L, 31L));
        when(tokenMapper.selectRevokedIdsForCleanup(any(), eq(50))).thenReturn(List.of(32L));
        when(tokenMapper.deleteBatchByIds(eq(List.of(30L, 31L)))).thenReturn(2);
        when(tokenMapper.deleteBatchByIds(eq(List.of(32L)))).thenReturn(1);

        // Full first batch (50 items -> triggers second batch check; capped at maxBatches=2)
        List<Long> fiftyIds = java.util.stream.LongStream.rangeClosed(1, 50).boxed().toList();
        when(chatMapper.selectLifecycleArchivableIds(any(), eq(50)))
                .thenReturn(fiftyIds)
                .thenReturn(List.of(51L));
        when(chatMapper.archiveBatchByIds(eq(fiftyIds), any())).thenReturn(50);
        when(chatMapper.deleteBatchByIds(eq(fiftyIds))).thenReturn(50);
        when(chatMapper.archiveBatchByIds(eq(List.of(51L)), any())).thenReturn(1);
        when(chatMapper.deleteBatchByIds(eq(List.of(51L)))).thenReturn(1);

        TableLifecycleArchiverService service = new TableLifecycleArchiverService(
                props, new ScalingProperties(), agentMapper, mockMapper, alertMapper, tokenMapper, chatMapper, null);

        TableLifecycleArchiverService.LifecycleRunReport report = service.runLifecycleCleanup();

        assertThat(report.skipped()).isFalse();
        assertThat(report.agentRuns()).isEqualTo(new TableLifecycleArchiverService.TableCount(3, 3));
        assertThat(report.mockExamSessions()).isEqualTo(new TableLifecycleArchiverService.TableCount(0, 2));
        assertThat(report.alertNotifications()).isEqualTo(new TableLifecycleArchiverService.TableCount(0, 1));
        assertThat(report.refreshTokens()).isEqualTo(new TableLifecycleArchiverService.TableCount(0, 3));
        assertThat(report.chatMessages()).isEqualTo(new TableLifecycleArchiverService.TableCount(51, 51));
    }

    @Test
    void skipsArchiveInsertsWhenArchiveDisabled() {
        TableLifecycleProperties props = new TableLifecycleProperties();
        props.setBatchSize(50);
        props.setMaxBatchesPerTable(1);
        props.setBatchPauseMillis(0L);
        props.setArchiveEnabled(false);

        BizAiAgentRunMapper agentMapper = mock(BizAiAgentRunMapper.class);
        BizChatMessageMapper chatMapper = mock(BizChatMessageMapper.class);
        when(agentMapper.selectLifecycleArchivableIds(any(), eq(50))).thenReturn(List.of(1L));
        when(agentMapper.deleteBatchByIds(List.of(1L))).thenReturn(1);
        when(chatMapper.selectLifecycleArchivableIds(any(), eq(50))).thenReturn(List.of(2L));
        when(chatMapper.deleteBatchByIds(List.of(2L))).thenReturn(1);

        TableLifecycleArchiverService service = new TableLifecycleArchiverService(
                props,
                new ScalingProperties(),
                agentMapper,
                mock(BizMockExamSessionMapper.class),
                mock(BizAlertNotificationMapper.class),
                mock(SysRefreshTokenMapper.class),
                chatMapper,
                null);

        TableLifecycleArchiverService.LifecycleRunReport report = service.runLifecycleCleanup();
        assertThat(report.agentRuns()).isEqualTo(new TableLifecycleArchiverService.TableCount(0, 1));
        assertThat(report.chatMessages()).isEqualTo(new TableLifecycleArchiverService.TableCount(0, 1));
        verify(agentMapper, never()).archiveBatchByIds(anyList(), any());
        verify(chatMapper, never()).archiveBatchByIds(anyList(), any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void skipsExecutionWhenRedisDistributedLockIsHeldByAnotherNodeAndReleasesWhenAcquired() {
        TableLifecycleProperties props = new TableLifecycleProperties();
        props.setBatchPauseMillis(0L);
        ScalingProperties scaling = new ScalingProperties();
        scaling.setRedisEnabled(true);

        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.setIfAbsent(eq(TableLifecycleArchiverService.REDIS_LOCK_KEY), anyString(), any(Duration.class)))
                .thenReturn(Boolean.FALSE)
                .thenReturn(Boolean.TRUE);

        BizAiAgentRunMapper agentMapper = mock(BizAiAgentRunMapper.class);
        TableLifecycleArchiverService service = new TableLifecycleArchiverService(
                props,
                scaling,
                agentMapper,
                mock(BizMockExamSessionMapper.class),
                mock(BizAlertNotificationMapper.class),
                mock(SysRefreshTokenMapper.class),
                mock(BizChatMessageMapper.class),
                redis);

        TableLifecycleArchiverService.LifecycleRunReport skipped = service.runLifecycleCleanup();
        assertThat(skipped.skipped()).isTrue();
        assertThat(skipped.skipReason()).isEqualTo("REDIS_LOCK_HELD_BY_PEER");
        verify(agentMapper, never()).selectLifecycleArchivableIds(any(), anyInt());

        TableLifecycleArchiverService.LifecycleRunReport executed = service.runLifecycleCleanup();
        assertThat(executed.skipped()).isFalse();
        verify(redis, times(1)).execute(any(RedisScript.class), eq(List.of(TableLifecycleArchiverService.REDIS_LOCK_KEY)), anyString());
    }

    @Test
    void schedulerRespectsEnabledFlagAndRecordsAuditEventWithoutDuplicateAnnotationOnService() throws NoSuchMethodException {
        TableLifecycleProperties props = new TableLifecycleProperties();
        props.setEnabled(false);
        TableLifecycleArchiverService archiver = mock(TableLifecycleArchiverService.class);
        AuditLogService auditLogService = mock(AuditLogService.class);

        TableLifecycleScheduler scheduler = new TableLifecycleScheduler(props, archiver, auditLogService);
        scheduler.runScheduledCleanup();
        verify(archiver, never()).runLifecycleCleanup();
        verify(auditLogService, never()).recordEvent(any(), any(), any(), any(), any(), eq(true), any());

        props.setEnabled(true);
        TableLifecycleArchiverService.LifecycleRunReport report = new TableLifecycleArchiverService.LifecycleRunReport(
                false, null, 12L,
                new TableLifecycleArchiverService.TableCount(1, 1),
                new TableLifecycleArchiverService.TableCount(0, 2),
                new TableLifecycleArchiverService.TableCount(0, 3),
                new TableLifecycleArchiverService.TableCount(0, 4),
                new TableLifecycleArchiverService.TableCount(5, 5));
        when(archiver.runLifecycleCleanup()).thenReturn(report);

        scheduler.runScheduledCleanup();
        verify(auditLogService).recordEvent(
                eq("LIFECYCLE"), eq("TABLE_LIFECYCLE_RUN"), eq("SYSTEM"), eq("SCHEDULED"),
                anyString(), eq(true), eq(null));

        // Verify @AuditLog is ONLY on LifecycleAdminController.runNow(), NOT on TableLifecycleArchiverService.runLifecycleCleanup()
        Method serviceMethod = TableLifecycleArchiverService.class.getMethod("runLifecycleCleanup");
        assertThat(serviceMethod.getAnnotation(AuditLog.class)).isNull();

        Method controllerMethod = LifecycleAdminController.class.getMethod("runNow");
        AuditLog auditLog = controllerMethod.getAnnotation(AuditLog.class);
        assertThat(auditLog).isNotNull();
        assertThat(auditLog.module()).isEqualTo("LIFECYCLE");
        assertThat(auditLog.action()).isEqualTo("TABLE_LIFECYCLE_RUN");
    }
}
