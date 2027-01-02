package com.jiakao.ydt.agent.graph.async;

import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.Objects;

/**
 * 分布式 Agent 租约过期回收定时扫描器。
 *
 * <p>定期扫描租约已过期（或旧行 {@code expires_at} 已过期）的 {@code RUNNING} 运行记录并收口为
 * {@code FAILED / Interrupted}，确保节点宕机后 45 秒内即可释放页面轮询与用户重试空间。</p>
 */
@Slf4j
@Component
public class AgentLeaseRecoveryScheduler {

    private final AgentAsyncQueueCoordinator coordinator;

    public AgentLeaseRecoveryScheduler(AgentAsyncQueueCoordinator coordinator) {
        this.coordinator = Objects.requireNonNull(coordinator, "coordinator");
    }

    @Scheduled(
            fixedDelayString = "${app.scaling.lease-recovery-interval-ms:30000}",
            initialDelayString = "${app.scaling.lease-recovery-initial-delay-ms:15000}")
    public void recoverExpiredLeases() {
        try {
            int recovered = coordinator.recoverExpiredLeases(LocalDateTime.now());
            if (recovered > 0) {
                log.info("agent_lease_recovery_completed recovered={}", recovered);
            }
        } catch (RuntimeException ex) {
            log.warn("agent_lease_recovery_failed errorType={}", ex.getClass().getSimpleName());
        }
    }
}
