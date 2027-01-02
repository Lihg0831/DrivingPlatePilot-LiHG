package com.jiakao.ydt.lifecycle;

import com.jiakao.ydt.common.R;
import com.jiakao.ydt.security.audit.AuditLog;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * 管理员手动触发高频表冷归档与 TTL 清理接口（包 6 R3 / AC-S6-11）。
 */
@RestController
@RequestMapping("/admin/lifecycle")
@PreAuthorize("hasRole('ADMIN')")
public class LifecycleAdminController {

    private final TableLifecycleArchiverService archiverService;
    private final TableLifecycleProperties properties;

    public LifecycleAdminController(
            TableLifecycleArchiverService archiverService,
            TableLifecycleProperties properties) {
        this.archiverService = Objects.requireNonNull(archiverService, "archiverService");
        this.properties = Objects.requireNonNull(properties, "properties");
    }

    @PostMapping("/run")
    @AuditLog(
            module = "LIFECYCLE",
            action = "TABLE_LIFECYCLE_RUN",
            resourceType = "SYSTEM",
            summarySpel = "'管理员手动触发高频表归档清理'")
    public R<TableLifecycleArchiverService.LifecycleRunReport> runNow() {
        return R.ok(archiverService.runLifecycleCleanup());
    }

    @GetMapping("/config")
    public R<Map<String, Object>> config() {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("enabled", properties.isEnabled());
        view.put("archiveEnabled", properties.isArchiveEnabled());
        view.put("cron", properties.getCron());
        view.put("batchSize", properties.effectiveBatchSize());
        view.put("maxBatchesPerTable", properties.effectiveMaxBatchesPerTable());
        view.put("batchPauseMillis", properties.effectiveBatchPauseMillis());
        view.put("agentRunRetentionDays", properties.effectiveAgentRunRetentionDays());
        view.put("mockExamSessionRetentionDays", properties.effectiveMockExamSessionRetentionDays());
        view.put("alertReadRetentionDays", properties.effectiveAlertReadRetentionDays());
        view.put("refreshTokenRetentionDays", properties.effectiveRefreshTokenRetentionDays());
        view.put("chatMessageRetentionDays", properties.effectiveChatMessageRetentionDays());
        return R.ok(view);
    }
}
