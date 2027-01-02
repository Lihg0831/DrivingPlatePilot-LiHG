package com.jiakao.ydt.insurance.service;

import com.jiakao.ydt.alert.event.ExamResultRecordedEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * 考场成绩录入事件监听器（独立事务回写预测快照真实结果，并在 FAILED 时自动生成理赔待办）。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class InsuranceExamEventListener {

    private final PassRatePredictionService passRatePredictionService;
    private final InsuranceService insuranceService;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void onExamResultRecorded(ExamResultRecordedEvent event) {
        if (event == null) {
            return;
        }
        try {
            passRatePredictionService.backfillActualOutcome(
                    event.studentId(), event.examSubject(), event.status(), event.registrationId());
        } catch (Throwable ex) {
            log.warn("pass_rate_backfill_failed regId={} err={}",
                    event.registrationId(), ex.getClass().getSimpleName());
        }
        try {
            if ("FAILED".equalsIgnoreCase(event.status())) {
                insuranceService.handleFailedExamAutoClaim(event);
            }
        } catch (Throwable ex) {
            log.warn("insurance_auto_claim_failed regId={} err={}",
                    event.registrationId(), ex.getClass().getSimpleName());
        }
    }
}
