package com.jiakao.ydt.compliance.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.jiakao.ydt.compliance.entity.BizAccountDeletionRequest;
import com.jiakao.ydt.compliance.mapper.BizAccountDeletionRequestMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

/**
 * 账号注销冷静期到期调度器（FEAT-04 / AG-5）。
 */
@Slf4j
@Component
public class AccountDeletionScheduler {

    private final BizAccountDeletionRequestMapper deletionRequestMapper;
    private final AccountDeletionService accountDeletionService;
    private final Clock clock;

    @Autowired
    public AccountDeletionScheduler(
            BizAccountDeletionRequestMapper deletionRequestMapper,
            AccountDeletionService accountDeletionService) {
        this(deletionRequestMapper, accountDeletionService,
                Clock.system(LegalDocumentService.SHANGHAI_ZONE));
    }

    public AccountDeletionScheduler(
            BizAccountDeletionRequestMapper deletionRequestMapper,
            AccountDeletionService accountDeletionService,
            Clock clock) {
        this.deletionRequestMapper = Objects.requireNonNull(deletionRequestMapper, "deletionRequestMapper");
        this.accountDeletionService = Objects.requireNonNull(accountDeletionService, "accountDeletionService");
        this.clock = clock == null ? Clock.system(LegalDocumentService.SHANGHAI_ZONE) : clock;
    }

    @Scheduled(
            fixedDelayString = "${app.compliance.deletion-scan-interval-ms:300000}",
            initialDelayString = "${app.compliance.deletion-scan-initial-delay-ms:60000}"
    )
    public void scheduledProcessDueDeletions() {
        processDueDeletions();
    }

    public int processDueDeletions() {
        LocalDateTime now = LocalDateTime.now(clock);
        List<BizAccountDeletionRequest> dueList = deletionRequestMapper.selectList(
                new LambdaQueryWrapper<BizAccountDeletionRequest>()
                        .eq(BizAccountDeletionRequest::getStatus, AccountDeletionService.STATUS_PENDING_COOLDOWN)
                        .le(BizAccountDeletionRequest::getCooldownUntil, now)
                        .orderByAsc(BizAccountDeletionRequest::getCooldownUntil)
                        .last("LIMIT 100"));
        if (dueList == null || dueList.isEmpty()) {
            return 0;
        }
        int processed = 0;
        for (BizAccountDeletionRequest req : dueList) {
            try {
                if (accountDeletionService.anonymizeUserAccount(req)) {
                    processed++;
                }
            } catch (RuntimeException ex) {
                log.warn("account_deletion_anonymize_failed requestId={} userId={} errorType={}",
                        req.getId(), req.getUserId(), ex.getClass().getSimpleName());
            }
        }
        return processed;
    }
}
