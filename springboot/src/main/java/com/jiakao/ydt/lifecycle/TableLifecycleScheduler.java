package com.jiakao.ydt.lifecycle;

import com.jiakao.ydt.security.audit.AuditLogService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Objects;

/**
 * 高频表冷归档与 TTL 清理定时调度器（包 6 R3 / AC-S6-11）。
 *
 * <p>在无 HTTP 请求上下文的定时执行路径上，显式调用 {@link AuditLogService#recordEvent}
 * 记入 1 条模块为 {@code LIFECYCLE}、动作为 {@code TABLE_LIFECYCLE_RUN} 的操作审计日志。</p>
 */
@Slf4j
@Component
public class TableLifecycleScheduler {

    private final TableLifecycleProperties properties;
    private final TableLifecycleArchiverService archiverService;
    private final AuditLogService auditLogService;

    public TableLifecycleScheduler(
            TableLifecycleProperties properties,
            TableLifecycleArchiverService archiverService,
            AuditLogService auditLogService) {
        this.properties = Objects.requireNonNull(properties, "properties");
        this.archiverService = Objects.requireNonNull(archiverService, "archiverService");
        this.auditLogService = Objects.requireNonNull(auditLogService, "auditLogService");
    }

    @Scheduled(cron = "${app.lifecycle.cron:0 30 3 * * ?}", zone = "Asia/Shanghai")
    public void runScheduledCleanup() {
        if (!properties.isEnabled()) {
            return;
        }
        try {
            TableLifecycleArchiverService.LifecycleRunReport report = archiverService.runLifecycleCleanup();
            if (report.skipped()) {
                log.debug("table_lifecycle_scheduled_skipped reason={}", report.skipReason());
                return;
            }
            auditLogService.recordEvent(
                    "LIFECYCLE",
                    "TABLE_LIFECYCLE_RUN",
                    "SYSTEM",
                    "SCHEDULED",
                    "定时任务执行高频表归档清理：" + report.toSummary(),
                    true,
                    null);
        } catch (RuntimeException ex) {
            log.warn("table_lifecycle_scheduled_failed errorType={}", ex.getClass().getSimpleName());
            auditLogService.recordEvent(
                    "LIFECYCLE",
                    "TABLE_LIFECYCLE_RUN",
                    "SYSTEM",
                    "SCHEDULED",
                    "定时任务执行高频表归档清理失败",
                    false,
                    ex.getClass().getSimpleName());
        }
    }
}
