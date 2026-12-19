package com.jiakao.ydt.agent.graph.l2;

import com.jiakao.ydt.agent.model.DrivingAgentStep;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.tool.MockExamStatsTool;
import com.jiakao.ydt.agent.tool.StudentProfileTool;
import com.jiakao.ydt.agent.tool.StudentProgressContextTool;
import com.jiakao.ydt.agent.tool.StudentQuestionActionTool;
import com.jiakao.ydt.agent.tool.WrongBookTool;
import com.jiakao.ydt.dto.aihistory.AiAgentToolTrace;

import java.time.LocalDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;

/**
 * SPEC-04 FR-04-01 / T4-1：L2 确定性并发 SQL 取证的不可变快照 DTO。
 *
 * <p>保证确定性顺序与去重，绝不依赖并发线程的完成先后顺序。</p>
 */
public final class DeterministicFactSnapshot {

    private DeterministicFactSnapshot() {
    }

    /**
     * 学员角色 L2 确定性取证快照。
     *
     * @param profile                学员档案（可选工具，失败时可为 {@code null}）
     * @param examStats              模拟考试统计（必需工具，非空）
     * @param wrongBook              错题本统计（可选工具，失败时可为 {@code null}）
     * @param steps                  固定顺序的步骤列表（STUDENT_PROFILE → MOCK_EXAM_STATS → WRONG_BOOK [→ STUDENT_QUESTION_ACTIONS] [→ STUDENT_PROGRESS]）
     * @param caveats                去重且顺序稳定的告警提示
     * @param degraded               是否存在可选工具失败或超时降级
     * @param empty                  是否无可用练习与错题数据
     * @param factCutoffAt           本次运行捕获的事实截止时间点
     * @param maxObservedConcurrency 本次取证观测到的峰值并发数（严格 ≤ 2）
     * @param questionActions        收藏与标记统计（可选，未注册或失败时为 {@code null}）
     * @param progressContext        报考、预约与练车进度（可选，未注册或失败时为 {@code null}）
     */
    public record StudentFactsSnapshot(
            StudentProfileTool.Result profile,
            MockExamStatsTool.Stats examStats,
            WrongBookTool.Result wrongBook,
            List<DrivingAgentStep> steps,
            List<String> caveats,
            boolean degraded,
            boolean empty,
            LocalDateTime factCutoffAt,
            int maxObservedConcurrency,
            StudentQuestionActionTool.Result questionActions,
            StudentProgressContextTool.Result progressContext) {

        public StudentFactsSnapshot {
            Objects.requireNonNull(examStats, "examStats");
            Objects.requireNonNull(factCutoffAt, "factCutoffAt");
            steps = steps == null ? List.of() : steps.stream().filter(Objects::nonNull).toList();
            caveats = deduplicateTexts(caveats);
            maxObservedConcurrency = Math.max(0, maxObservedConcurrency);
        }

        /** 兼容构造器（Task 2 之前的所有调用方）：不包含收藏/标记与报考/练车进度快照。 */
        public StudentFactsSnapshot(
                StudentProfileTool.Result profile,
                MockExamStatsTool.Stats examStats,
                WrongBookTool.Result wrongBook,
                List<DrivingAgentStep> steps,
                List<String> caveats,
                boolean degraded,
                boolean empty,
                LocalDateTime factCutoffAt,
                int maxObservedConcurrency) {
            this(profile, examStats, wrongBook, steps, caveats, degraded, empty,
                    factCutoffAt, maxObservedConcurrency, null, null);
        }
    }

    /**
     * 角色（教练 / 驾校 / 管理员）L2 确定性取证快照。
     *
     * @param bundle                 确定性合并与归一化后的角色事实包
     * @param steps                  按任务声明固定顺序排列的工具执行轨迹
     * @param caveats                去重且顺序稳定的告警提示
     * @param degraded               是否存在部分工具失败或超时降级
     * @param empty                  当前范围是否无业务数据（NO_DATA）
     * @param factCutoffAt           本次运行捕获的事实截止时间点
     * @param maxObservedConcurrency 本次取证观测到的峰值并发数（严格 ≤ 2）
     */
    public record RoleFactsSnapshot(
            RoleAgentFactBundle bundle,
            List<AiAgentToolTrace> steps,
            List<String> caveats,
            boolean degraded,
            boolean empty,
            LocalDateTime factCutoffAt,
            int maxObservedConcurrency) {

        public RoleFactsSnapshot {
            Objects.requireNonNull(bundle, "bundle");
            Objects.requireNonNull(factCutoffAt, "factCutoffAt");
            steps = steps == null ? List.of() : steps.stream().filter(Objects::nonNull).toList();
            caveats = deduplicateTexts(caveats);
            maxObservedConcurrency = Math.max(0, maxObservedConcurrency);
        }
    }

    private static List<String> deduplicateTexts(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        LinkedHashSet<String> dedup = new LinkedHashSet<>();
        for (String item : raw) {
            if (item != null && !item.isBlank()) {
                dedup.add(item.trim());
            }
        }
        return List.copyOf(dedup);
    }
}
