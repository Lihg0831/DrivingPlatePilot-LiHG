package com.jiakao.ydt.ai.chatagent;

import com.jiakao.ydt.copilot.dto.AiActionCardVO;
import com.jiakao.ydt.dto.AiReviewTrendVO;
import com.jiakao.ydt.dto.AiSource;
import com.jiakao.ydt.dto.SchoolPublicCardVO;
import com.jiakao.ydt.security.SecurityUser;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Per-turn server-owned context passed to {@link HomeChatToolExecutor}.
 * Holds trusted identity, temporal cutoff, and thread-safe result/budget accumulators.
 */
public final class HomeChatToolContext {

    public static final int TOTAL_FACT_CHAR_BUDGET = 6000;

    private final SecurityUser user;
    private final String roleCode;
    private final LocalDateTime now;
    private final Integer subjectHint;
    private final Object lock = new Object();
    private final Set<String> dataSourceLabels = new LinkedHashSet<>();
    private final Map<String, AiSource> ragSourcesByKey = new LinkedHashMap<>();
    private final Map<String, AiReviewTrendVO> chartsByKey = new LinkedHashMap<>();
    private final Map<Long, SchoolPublicCardVO> queriedSchoolsById = new LinkedHashMap<>();
    private HomeChatReadRepository.WeakDrillHint weakDrillHint;
    private final List<AiActionCardVO> actionCards = new ArrayList<>();
    private final AtomicBoolean ragUnavailable = new AtomicBoolean(false);
    private final AtomicInteger remainingFactChars = new AtomicInteger(TOTAL_FACT_CHAR_BUDGET);

    private HomeChatToolContext(
            SecurityUser user,
            String roleCode,
            LocalDateTime now,
            Integer subjectHint) {
        this.user = user;
        this.roleCode = roleCode;
        this.now = now == null ? LocalDateTime.now() : now;
        this.subjectHint = subjectHint;
    }

    public static HomeChatToolContext of(SecurityUser user, LocalDateTime now, Integer subjectHint) {
        return new HomeChatToolContext(user, HomeChatToolCatalog.resolveRoleCode(user), now, subjectHint);
    }

    public SecurityUser user() {
        return user;
    }

    public String roleCode() {
        return roleCode;
    }

    public LocalDateTime now() {
        return now;
    }

    public Integer subjectHint() {
        return subjectHint;
    }

    public void addDataSource(String label) {
        if (label == null || label.isBlank()) {
            return;
        }
        synchronized (lock) {
            dataSourceLabels.add(label.trim());
        }
    }

    public void addRagSources(List<AiSource> sources) {
        if (sources == null || sources.isEmpty()) {
            return;
        }
        synchronized (lock) {
            for (AiSource source : sources) {
                if (source == null) {
                    continue;
                }
                String key = source.id() != null && !source.id().isBlank()
                        ? source.id()
                        : ("q:" + source.questionId());
                ragSourcesByKey.putIfAbsent(key, source);
            }
        }
    }

    public void markRagUnavailable() {
        ragUnavailable.set(true);
    }

    public boolean isRagUnavailable() {
        return ragUnavailable.get();
    }

    public List<String> dataSources() {
        synchronized (lock) {
            return List.copyOf(dataSourceLabels);
        }
    }

    public List<AiSource> ragSources() {
        synchronized (lock) {
            return new ArrayList<>(ragSourcesByKey.values());
        }
    }

    public void addCharts(List<AiReviewTrendVO> charts) {
        if (charts == null || charts.isEmpty()) {
            return;
        }
        synchronized (lock) {
            for (AiReviewTrendVO chart : charts) {
                if (chart == null || chartsByKey.size() >= 2) {
                    continue;
                }
                String key = chart.type() + "|" + chart.scopeLabel() + "|" + chart.windowDays();
                chartsByKey.putIfAbsent(key, chart);
            }
        }
    }

    public List<AiReviewTrendVO> charts() {
        synchronized (lock) {
            return List.copyOf(chartsByKey.values());
        }
    }

    public void addQueriedSchools(List<SchoolPublicCardVO> schools) {
        if (schools == null || schools.isEmpty()) {
            return;
        }
        synchronized (lock) {
            for (SchoolPublicCardVO s : schools) {
                if (s != null && s.getId() != null) {
                    queriedSchoolsById.putIfAbsent(s.getId(), s);
                }
            }
        }
    }

    public List<SchoolPublicCardVO> queriedSchools() {
        synchronized (lock) {
            return List.copyOf(queriedSchoolsById.values());
        }
    }

    public void setWeakDrillHintIfAbsent(HomeChatReadRepository.WeakDrillHint hint) {
        if (hint == null) {
            return;
        }
        synchronized (lock) {
            if (this.weakDrillHint == null) {
                this.weakDrillHint = hint;
            }
        }
    }

    public HomeChatReadRepository.WeakDrillHint weakDrillHint() {
        synchronized (lock) {
            return weakDrillHint;
        }
    }

    public void addActionCards(List<AiActionCardVO> cards) {
        if (cards == null || cards.isEmpty()) {
            return;
        }
        synchronized (lock) {
            for (AiActionCardVO card : cards) {
                if (card != null && actionCards.size() < 2) {
                    actionCards.add(card);
                }
            }
        }
    }

    public List<AiActionCardVO> actionCards() {
        synchronized (lock) {
            return List.copyOf(actionCards);
        }
    }

    /**
     * Atomically reserves characters against the turn-wide 6000-char fact budget and enforces
     * the per-tool character cap.
     */
    public String consumeFactBudget(String payload, int maxPerToolChars) {
        String safe = HomeChatReadRepository.sanitizeAndClamp(payload, Math.max(0, maxPerToolChars));
        if (safe.isEmpty()) {
            return "{}";
        }
        int desired = safe.length();
        int granted = reserveChars(desired);
        if (granted <= 0) {
            return "{}";
        }
        if (safe.length() <= granted) {
            return safe;
        }
        if (granted <= 12) {
            return safe.substring(0, granted);
        }
        return safe.substring(0, granted - 12) + "...(已截断)";
    }

    private int reserveChars(int desired) {
        while (true) {
            int current = remainingFactChars.get();
            if (current <= 0) {
                return 0;
            }
            int take = Math.min(current, desired);
            if (remainingFactChars.compareAndSet(current, current - take)) {
                return take;
            }
        }
    }
}
