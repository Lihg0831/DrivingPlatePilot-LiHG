package com.jiakao.ydt.feedbackai.event;

import com.jiakao.ydt.feedback.event.PlatformFeedbackSubmittedEvent;
import com.jiakao.ydt.feedbackai.service.FeedbackAiTriageService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.Objects;

/**
 * 平台反馈提交后事务提交监听器：触发确定性首轮分诊与单飞异步 LLM 精炼。
 *
 * <p>严格不声明 {@code @Transactional(REQUIRED)} 且整体包裹 {@code try/catch}，
 * 任何异常绝不向上冒泡影响已提交的反馈创建流程。</p>
 */
@Component
public class FeedbackTriageEventListener {

    private static final Logger log = LoggerFactory.getLogger(FeedbackTriageEventListener.class);

    private final FeedbackAiTriageService triageService;

    public FeedbackTriageEventListener(FeedbackAiTriageService triageService) {
        this.triageService = Objects.requireNonNull(triageService, "triageService");
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onFeedbackSubmitted(PlatformFeedbackSubmittedEvent event) {
        if (event == null) {
            return;
        }
        try {
            triageService.onFeedbackSubmitted(event);
        } catch (Throwable ex) {
            log.warn("feedback_ai_triage_listener_failed feedbackId={} errorType={}",
                    event.feedbackId(), ex.getClass().getSimpleName());
        }
    }
}
