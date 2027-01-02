package com.jiakao.ydt.agent.graph.async;

import java.time.Duration;
import java.time.LocalDateTime;

/**
 * 分布式 Agent 异步队列准入与租约心跳协调 SPI（包 6 R3）。
 *
 * <p>单机默认实现通过本地 {@code Semaphore} 保障容量并通过数据库写入节点租约；
 * Redis 启用后通过 Redis ZSet + Lua 实现跨实例全局并发上限控制。</p>
 */
public interface AgentAsyncQueueCoordinator {

    boolean tryAcquireGlobalSlot(String tokenId, int maxGlobalCapacity, Duration leaseTtl);

    void renewGlobalSlot(String tokenId, Duration leaseTtl);

    void releaseGlobalSlot(String tokenId);

    void claimLease(long runId, String nodeId, Duration leaseTtl);

    void renewLease(long runId, String nodeId, Duration leaseTtl);

    int recoverExpiredLeases(LocalDateTime now);
}
