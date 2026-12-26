package com.jiakao.ydt.examai.controller;

import com.jiakao.ydt.ai.AiRequestGuard;
import com.jiakao.ydt.chat.service.ChatIdentityResolver;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.examai.dto.ExamReviewRequest;
import com.jiakao.ydt.examai.dto.ExamReviewSummaryVO;
import com.jiakao.ydt.examai.dto.QuestionTutorRequest;
import com.jiakao.ydt.examai.service.ExamResultReviewService;
import com.jiakao.ydt.examai.service.QuestionTutorService;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.SecurityUtils;
import jakarta.annotation.PreDestroy;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Exam AI endpoints: single-question streaming AI tutor and post-exam loss attribution review.
 *
 * <p>SSE endpoints explicitly intercept {@link BusinessException} (validation, rate-limit, anti-cheat)
 * and emit a single {@code event: error} frame followed by {@link SseEmitter#complete()} so clients
 * sending {@code Accept: text/event-stream} never receive HTTP {@code 406 Not Acceptable}.</p>
 */
@RestController
@RequestMapping("/ai")
public class ExamAiController {

    private static final Logger log = LoggerFactory.getLogger(ExamAiController.class);
    private static final long SSE_EMITTER_TIMEOUT_MS = 60_000L;
    private static final long HEARTBEAT_INTERVAL_SECONDS = 15L;
    private static final int STREAM_ADMISSION_CAPACITY = 16;

    private final QuestionTutorService questionTutorService;
    private final ExamResultReviewService examResultReviewService;
    private final AiRequestGuard requestGuard;
    private final ScheduledExecutorService heartbeatExecutor;
    private final ExecutorService streamExecutor;
    private final Semaphore streamAdmission = new Semaphore(STREAM_ADMISSION_CAPACITY);

    public ExamAiController(
            QuestionTutorService questionTutorService,
            ExamResultReviewService examResultReviewService,
            AiRequestGuard requestGuard) {
        this.questionTutorService = Objects.requireNonNull(questionTutorService, "questionTutorService");
        this.examResultReviewService = Objects.requireNonNull(examResultReviewService, "examResultReviewService");
        this.requestGuard = Objects.requireNonNull(requestGuard, "requestGuard");
        this.heartbeatExecutor = Executors.newScheduledThreadPool(2, runnable -> {
            Thread t = new Thread(runnable, "exam-ai-sse-heartbeat");
            t.setDaemon(true);
            return t;
        });
        this.streamExecutor = new ThreadPoolExecutor(
                8,
                16,
                30L,
                TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(32),
                runnable -> {
                    Thread t = new Thread(runnable, "exam-ai-sse-stream");
                    t.setDaemon(true);
                    return t;
                },
                new ThreadPoolExecutor.AbortPolicy());
    }

    @PreDestroy
    public void destroy() {
        heartbeatExecutor.shutdownNow();
        streamExecutor.shutdownNow();
    }

    @PostMapping(value = "/exam-tutor/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @PreAuthorize("hasRole('STUDENT')")
    public SseEmitter streamTutor(
            @RequestBody(required = false) QuestionTutorRequest req,
            HttpServletRequest servletRequest) {
        SecurityUser user = SecurityUtils.requireUser();
        return handleTutorStream(user, false, req, servletRequest);
    }

    @PostMapping(value = "/exam-tutor/public/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter publicStreamTutor(
            @RequestBody(required = false) QuestionTutorRequest req,
            HttpServletRequest servletRequest) {
        SecurityUser maybeUser = SecurityUtils.currentUser();
        return handleTutorStream(maybeUser, true, req, servletRequest);
    }

    @PostMapping("/exam-review")
    @PreAuthorize("hasRole('STUDENT')")
    public R<ExamReviewSummaryVO> review(@RequestBody(required = false) ExamReviewRequest req) {
        SecurityUser user = SecurityUtils.requireUser();
        requestGuard.checkExamReview(user, null);
        return R.ok(examResultReviewService.reviewForStudent(user, req));
    }

    @PostMapping("/exam-review/public")
    public R<ExamReviewSummaryVO> publicReview(
            @RequestBody(required = false) ExamReviewRequest req,
            HttpServletRequest servletRequest) {
        String clientIp = ChatIdentityResolver.extractClientIp(servletRequest);
        requestGuard.checkExamReview(null, clientIp);
        return R.ok(examResultReviewService.reviewForGuest(req));
    }

    private SseEmitter handleTutorStream(
            SecurityUser user,
            boolean publicEndpoint,
            QuestionTutorRequest req,
            HttpServletRequest servletRequest) {
        QuestionTutorService.PreparedTutorContext prepared;
        try {
            if (publicEndpoint) {
                requestGuard.checkExamTutor(null, ChatIdentityResolver.extractClientIp(servletRequest));
            } else {
                requestGuard.checkExamTutor(user, null);
            }
            prepared = questionTutorService.validateAndPrepare(user, publicEndpoint, req);
        } catch (BusinessException ex) {
            return immediateErrorEmitter(ex);
        }

        if (!streamAdmission.tryAcquire()) {
            return immediateErrorEmitter(new BusinessException(429, "RATE_LIMITED: AI 讲题服务暂时繁忙，请稍后重试"));
        }

        SseEmitter emitter = new SseEmitter(SSE_EMITTER_TIMEOUT_MS);
        TutorStreamLifecycle lifecycle = new TutorStreamLifecycle(streamAdmission);
        emitter.onCompletion(lifecycle::onTerminated);
        emitter.onTimeout(lifecycle::onTerminated);
        emitter.onError(err -> lifecycle.onTerminated());

        Map<String, String> mdcContext = MDC.getCopyOfContextMap();
        try {
            ScheduledFuture<?> heartbeat = heartbeatExecutor.scheduleAtFixedRate(
                    () -> lifecycle.sendHeartbeat(emitter),
                    HEARTBEAT_INTERVAL_SECONDS,
                    HEARTBEAT_INTERVAL_SECONDS,
                    TimeUnit.SECONDS);
            lifecycle.setHeartbeat(heartbeat);

            Future<?> future = streamExecutor.submit(() -> {
                if (mdcContext == null || mdcContext.isEmpty()) {
                    MDC.clear();
                } else {
                    MDC.setContextMap(mdcContext);
                }
                try {
                    questionTutorService.streamPrepared(
                            prepared,
                            req,
                            frame -> lifecycle.sendEvent(emitter, frame.event(), frame.data()),
                            lifecycle.cancelled());
                } catch (BusinessException bizEx) {
                    lifecycle.sendEvent(emitter, "error", QuestionTutorService.buildErrorPayload(bizEx));
                } catch (Throwable err) {
                    log.warn("exam_tutor_sse_failed errorType={}", err.getClass().getSimpleName());
                    lifecycle.sendEvent(emitter, "error", Map.of(
                            "code", 500,
                            "errorCode", "STREAM_FAILED",
                            "message", "AI 讲题服务暂时不可用，请稍后重试"));
                } finally {
                    lifecycle.complete(emitter);
                    MDC.clear();
                }
            });
            lifecycle.setFuture(future);
        } catch (Throwable submitErr) {
            log.warn("exam_tutor_sse_submit_failed errorType={}", submitErr.getClass().getSimpleName());
            lifecycle.sendEvent(emitter, "error", Map.of(
                    "code", 429,
                    "errorCode", "RATE_LIMITED",
                    "message", "AI 讲题服务暂时繁忙，请稍后重试"));
            lifecycle.complete(emitter);
        }
        return emitter;
    }

    private SseEmitter immediateErrorEmitter(BusinessException ex) {
        SseEmitter emitter = new SseEmitter(10_000L);
        try {
            emitter.send(SseEmitter.event()
                    .name("error")
                    .data(QuestionTutorService.buildErrorPayload(ex)));
        } catch (IOException | IllegalStateException ignored) {
            // Client already disconnected
        } finally {
            try {
                emitter.complete();
            } catch (RuntimeException ignored) {
            }
        }
        return emitter;
    }

    private static final class TutorStreamLifecycle {
        private final Object lock = new Object();
        private final AtomicBoolean cancelled = new AtomicBoolean(false);
        private final Semaphore admission;
        private ScheduledFuture<?> heartbeat;
        private Future<?> future;
        private boolean completed;
        private boolean admissionReleased;

        private TutorStreamLifecycle(Semaphore admission) {
            this.admission = admission;
        }

        private AtomicBoolean cancelled() {
            return cancelled;
        }

        private void setHeartbeat(ScheduledFuture<?> heartbeat) {
            synchronized (lock) {
                this.heartbeat = heartbeat;
                if (completed || cancelled.get()) {
                    cancelHeartbeatLocked();
                }
            }
        }

        private void setFuture(Future<?> future) {
            synchronized (lock) {
                this.future = future;
                if (cancelled.get()) {
                    future.cancel(true);
                }
            }
        }

        private void sendEvent(SseEmitter emitter, String name, Object data) {
            synchronized (lock) {
                if (completed || cancelled.get()) {
                    return;
                }
                try {
                    emitter.send(SseEmitter.event().name(name).data(data));
                } catch (IOException | IllegalStateException ex) {
                    cancelled.set(true);
                    cancelHeartbeatLocked();
                }
            }
        }

        private void sendHeartbeat(SseEmitter emitter) {
            synchronized (lock) {
                if (completed || cancelled.get()) {
                    return;
                }
                try {
                    emitter.send(SseEmitter.event().comment("keep-alive"));
                } catch (IOException | IllegalStateException ex) {
                    cancelled.set(true);
                    cancelHeartbeatLocked();
                }
            }
        }

        private void onTerminated() {
            synchronized (lock) {
                cancelled.set(true);
                cancelHeartbeatLocked();
                releaseAdmissionLocked();
                if (!completed && future != null) {
                    future.cancel(true);
                }
            }
        }

        private void complete(SseEmitter emitter) {
            synchronized (lock) {
                if (completed) {
                    return;
                }
                completed = true;
                cancelHeartbeatLocked();
                releaseAdmissionLocked();
                try {
                    emitter.complete();
                } catch (RuntimeException ignored) {
                }
            }
        }

        private void cancelHeartbeatLocked() {
            if (heartbeat != null) {
                heartbeat.cancel(false);
                heartbeat = null;
            }
        }

        private void releaseAdmissionLocked() {
            if (!admissionReleased) {
                admissionReleased = true;
                admission.release();
            }
        }
    }
}
