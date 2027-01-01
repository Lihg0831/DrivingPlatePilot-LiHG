package com.jiakao.ydt.extnotify.scheduler;

import com.jiakao.ydt.extnotify.config.ExternalReminderProperties;
import com.jiakao.ydt.extnotify.dto.ExternalReminderScanSummaryVO;
import com.jiakao.ydt.extnotify.service.ExternalReminderService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 考前 24h / 约车前 2h 站外提醒定时扫描器（受 {@code app.external-reminder.enabled} 控制）。
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "app.external-reminder", name = "enabled", havingValue = "true")
public class ExternalReminderScheduler {

    private final ExternalReminderService externalReminderService;
    private final ExternalReminderProperties properties;

    @Scheduled(
            fixedDelayString = "${app.external-reminder.scan-interval-ms:300000}",
            initialDelayString = "${app.external-reminder.scan-initial-delay-ms:60000}")
    public void scheduledScan() {
        if (!properties.isEnabled()) {
            return;
        }
        try {
            ExternalReminderScanSummaryVO summary = externalReminderService.scanAndDispatch(false);
            if (summary.getExamSent() > 0 || summary.getApptSent() > 0 || summary.getFailed() > 0) {
                log.info("external_reminder_scan_summary examCandidates={} examSent={} apptCandidates={} apptSent={} skipped={} failed={}",
                        summary.getExamCandidates(),
                        summary.getExamSent(),
                        summary.getApptCandidates(),
                        summary.getApptSent(),
                        summary.getSkipped(),
                        summary.getFailed());
            }
        } catch (Throwable ex) {
            log.warn("external_reminder_scheduler_failed errorType={}", ex.getClass().getSimpleName());
        }
    }
}
