package com.jiakao.ydt.agent.graph.async;

import com.jiakao.ydt.mapper.BizAiAgentRunMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.stereotype.Component;

import java.sql.SQLSyntaxErrorException;
import java.time.Duration;
import java.time.LocalDateTime;

/**
 * 单机默认 Agent 异步队列与租约协调器。
 *
 * <p>全局并发由单机 {@code AgentGraphAsyncExecutor} 信号量控制；数据库租约读写具备
 * {@code Unknown column} 降级保护，兼容未包含 {@code lease_*} 列的旧库或轻量单测夹具。</p>
 */
@Slf4j
@Component
public class LocalAgentAsyncQueueCoordinator implements AgentAsyncQueueCoordinator {

    private final BizAiAgentRunMapper runMapper;
    private volatile boolean leaseColumnsAvailable = true;

    @Autowired
    public LocalAgentAsyncQueueCoordinator(ObjectProvider<BizAiAgentRunMapper> runMapperProvider) {
        this(runMapperProvider == null ? null : runMapperProvider.getIfAvailable());
    }

    public LocalAgentAsyncQueueCoordinator() {
        this((BizAiAgentRunMapper) null);
    }

    public LocalAgentAsyncQueueCoordinator(BizAiAgentRunMapper runMapper) {
        this.runMapper = runMapper;
    }

    @Override
    public boolean tryAcquireGlobalSlot(String tokenId, int maxGlobalCapacity, Duration leaseTtl) {
        return true;
    }

    @Override
    public void renewGlobalSlot(String tokenId, Duration leaseTtl) {
        // Local single-node mode relies on in-process Semaphore.
    }

    @Override
    public void releaseGlobalSlot(String tokenId) {
        // Local single-node mode relies on in-process Semaphore.
    }

    @Override
    public void claimLease(long runId, String nodeId, Duration leaseTtl) {
        if (runMapper == null || runId <= 0 || nodeId == null || !leaseColumnsAvailable) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime expiresAt = now.plus(safeTtl(leaseTtl));
        try {
            runMapper.claimLease(runId, boundedNodeId(nodeId), now, expiresAt);
        } catch (BadSqlGrammarException ex) {
            handleBadSqlGrammar("claimLease", ex);
        }
    }

    @Override
    public void renewLease(long runId, String nodeId, Duration leaseTtl) {
        if (runMapper == null || runId <= 0 || nodeId == null || !leaseColumnsAvailable) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime expiresAt = now.plus(safeTtl(leaseTtl));
        try {
            runMapper.renewLease(runId, boundedNodeId(nodeId), now, expiresAt);
        } catch (BadSqlGrammarException ex) {
            handleBadSqlGrammar("renewLease", ex);
        }
    }

    @Override
    public int recoverExpiredLeases(LocalDateTime now) {
        if (runMapper == null) {
            return 0;
        }
        LocalDateTime effectiveNow = now == null ? LocalDateTime.now() : now;
        if (leaseColumnsAvailable) {
            try {
                return runMapper.recoverExpiredLeases(effectiveNow);
            } catch (BadSqlGrammarException ex) {
                handleBadSqlGrammar("recoverExpiredLeases", ex);
            }
        }
        return runMapper.recoverExpiredWithoutLeaseColumns(effectiveNow);
    }

    private void handleBadSqlGrammar(String operation, BadSqlGrammarException ex) {
        if (isUnknownColumn(ex)) {
            leaseColumnsAvailable = false;
            log.warn("agent_lease_columns_absent operation={} detail={}",
                    operation, ex.getMostSpecificCause().getMessage());
            return;
        }
        throw ex;
    }

    private static boolean isUnknownColumn(BadSqlGrammarException ex) {
        Throwable cause = ex.getCause();
        if (cause instanceof SQLSyntaxErrorException sqlEx && sqlEx.getMessage() != null) {
            return sqlEx.getMessage().contains("Unknown column");
        }
        String msg = ex.getMostSpecificCause().getMessage();
        return msg != null && msg.contains("Unknown column");
    }

    private static Duration safeTtl(Duration leaseTtl) {
        return (leaseTtl == null || leaseTtl.toMillis() < 1_000L) ? Duration.ofSeconds(45) : leaseTtl;
    }

    private static String boundedNodeId(String nodeId) {
        String trimmed = nodeId.trim();
        return trimmed.length() <= 64 ? trimmed : trimmed.substring(0, 64);
    }
}
