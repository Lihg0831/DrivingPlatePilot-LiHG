package com.jiakao.ydt.agent.graph.l2;

import com.jiakao.ydt.agent.coach.CoachStudentDetailFacts;
import com.jiakao.ydt.agent.coach.CoachStudentMonitorEngine;
import com.jiakao.ydt.agent.graph.l2.projection.CoachSchoolV2FactsProjector;
import com.jiakao.ydt.agent.graph.l2.projection.ProjectionSanitizer;
import com.jiakao.ydt.agent.graph.l2.projection.RoleFactsProjector;
import com.jiakao.ydt.agent.graph.l2.projection.StudentFactsProjector;
import com.jiakao.ydt.agent.model.StudentPreferences;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.school.SchoolCoachMonitorEngine;
import com.jiakao.ydt.agent.school.SchoolCoachQualityFacts;
import com.jiakao.ydt.agent.student.StudentDiagnosticSummary;
import com.jiakao.ydt.agent.student.StudentPlanBudget;
import com.jiakao.ydt.config.AiAgentProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * SPEC-04 FR-04-04 / §11 / T4-2：工具结果蒸馏与 Schema 绑定投影器（门面委托）。
 *
 * <p>职责委托至 {@link com.jiakao.ydt.agent.graph.l2.projection} 子包中的各角色投影器，
 * 严守零四舍五入逐字数字输出、HTML/内部表名/调试键剥离与码点截断契约。</p>
 */
@Component
public class ToolResultProjector {

    public static final int DEFAULT_MAX_TEXT_CODE_POINTS = ProjectionSanitizer.DEFAULT_MAX_TEXT_CODE_POINTS;
    public static final int DEFAULT_MAX_SNIPPET_CODE_POINTS = ProjectionSanitizer.DEFAULT_MAX_SNIPPET_CODE_POINTS;
    public static final int DEFAULT_MAX_WRONG_ITEMS = ProjectionSanitizer.DEFAULT_MAX_WRONG_ITEMS;

    private final AiAgentProperties properties;
    private final StudentFactsProjector studentFactsProjector = new StudentFactsProjector();
    private final RoleFactsProjector roleFactsProjector = new RoleFactsProjector();
    private final CoachSchoolV2FactsProjector coachSchoolV2FactsProjector = new CoachSchoolV2FactsProjector();

    @Autowired
    public ToolResultProjector(AiAgentProperties properties) {
        this.properties = Objects.requireNonNull(properties, "properties");
    }

    public ToolResultProjector() {
        this(new AiAgentProperties());
    }

    public boolean isDistillationEnabled() {
        AiAgentProperties.Graph graph = properties.getGraph();
        return graph == null || graph.isToolDistillationEnabled();
    }

    // ------------------------------------------------------------------
    // Output DTOs
    // ------------------------------------------------------------------

    public record DistilledSnippet(
            String sourceId,
            String chapter,
            String text,
            boolean truncated) {
        public DistilledSnippet {
            sourceId = sourceId == null ? "" : sourceId;
            chapter = chapter == null ? "" : chapter;
            text = text == null ? "" : text;
        }
    }

    public record DistilledFacts(
            String roleCode,
            boolean distilled,
            boolean truncated,
            LocalDateTime factCutoffAt,
            Map<String, Object> fields,
            List<DistilledSnippet> knowledgeSnippets,
            List<String> caveats,
            String promptText) {

        public DistilledFacts {
            roleCode = roleCode == null ? "" : roleCode.trim().toUpperCase(Locale.ROOT);
            fields = Collections.unmodifiableMap(new LinkedHashMap<>(fields == null ? Map.of() : fields));
            knowledgeSnippets = List.copyOf(knowledgeSnippets == null ? List.of() : knowledgeSnippets);
            caveats = List.copyOf(caveats == null ? List.of() : caveats);
            promptText = promptText == null ? "" : promptText;
        }
    }

    public record DistilledMapResult(Map<String, Object> fields, boolean truncated) {
        public DistilledMapResult {
            fields = Collections.unmodifiableMap(new LinkedHashMap<>(fields == null ? Map.of() : fields));
        }
    }

    // ------------------------------------------------------------------
    // Student facts projection
    // ------------------------------------------------------------------

    public DistilledFacts projectStudentFacts(
            DeterministicFactSnapshot.StudentFactsSnapshot snapshot,
            ConditionalKnowledgeSearchNode.Result ragResult) {
        return projectStudentFacts(snapshot, ragResult, isDistillationEnabled());
    }

    public DistilledFacts projectStudentFacts(
            DeterministicFactSnapshot.StudentFactsSnapshot snapshot,
            ConditionalKnowledgeSearchNode.Result ragResult,
            boolean distillEnabled) {
        return studentFactsProjector.projectV1(snapshot, ragResult, distillEnabled);
    }

    public DistilledFacts projectStudentFacts(
            DeterministicFactSnapshot.StudentFactsSnapshot snapshot,
            StudentDiagnosticSummary diagnostic,
            StudentPlanBudget budget,
            StudentPreferences prefs,
            ConditionalKnowledgeSearchNode.Result ragResult) {
        return projectStudentFacts(snapshot, diagnostic, budget, prefs, ragResult, isDistillationEnabled());
    }

    public DistilledFacts projectStudentFacts(
            DeterministicFactSnapshot.StudentFactsSnapshot snapshot,
            StudentDiagnosticSummary diagnostic,
            StudentPlanBudget budget,
            StudentPreferences prefs,
            ConditionalKnowledgeSearchNode.Result ragResult,
            boolean distillEnabled) {
        return studentFactsProjector.projectV2(snapshot, diagnostic, budget, prefs, ragResult, distillEnabled);
    }

    // ------------------------------------------------------------------
    // Role facts projection (COACH / SCHOOL / ADMIN)
    // ------------------------------------------------------------------

    public DistilledFacts projectRoleFacts(
            String roleCode,
            RoleAgentFactBundle bundle,
            ConditionalKnowledgeSearchNode.Result ragResult) {
        return projectRoleFacts(roleCode, bundle, ragResult, isDistillationEnabled());
    }

    public DistilledFacts projectRoleFacts(
            String roleCode,
            RoleAgentFactBundle bundle,
            ConditionalKnowledgeSearchNode.Result ragResult,
            boolean distillEnabled) {
        return roleFactsProjector.project(roleCode, bundle, ragResult, distillEnabled);
    }

    public DistilledFacts projectCoachV2Facts(
            CoachStudentDetailFacts.Snapshot snapshot,
            CoachStudentMonitorEngine.MonitorReport report,
            RoleAgentAnalysisType analysisType,
            ConditionalKnowledgeSearchNode.Result ragResult) {
        return projectCoachV2Facts(snapshot, report, analysisType, ragResult, isDistillationEnabled());
    }

    public DistilledFacts projectCoachV2Facts(
            CoachStudentDetailFacts.Snapshot snapshot,
            CoachStudentMonitorEngine.MonitorReport report,
            RoleAgentAnalysisType analysisType,
            ConditionalKnowledgeSearchNode.Result ragResult,
            boolean distillEnabled) {
        return coachSchoolV2FactsProjector.projectCoachV2(snapshot, report, analysisType, ragResult, distillEnabled);
    }

    public DistilledFacts projectSchoolV2Facts(
            SchoolCoachQualityFacts.Snapshot snapshot,
            SchoolCoachMonitorEngine.MonitorReport report,
            RoleAgentAnalysisType analysisType) {
        return projectSchoolV2Facts(snapshot, report, analysisType, isDistillationEnabled());
    }

    public DistilledFacts projectSchoolV2Facts(
            SchoolCoachQualityFacts.Snapshot snapshot,
            SchoolCoachMonitorEngine.MonitorReport report,
            RoleAgentAnalysisType analysisType,
            boolean distillEnabled) {
        return coachSchoolV2FactsProjector.projectSchoolV2(snapshot, report, analysisType, distillEnabled);
    }

    // ------------------------------------------------------------------
    // Generic map projection
    // ------------------------------------------------------------------

    public DistilledMapResult projectMap(Map<String, Object> raw, boolean distillEnabled) {
        return ProjectionSanitizer.projectMap(raw, distillEnabled);
    }
}
