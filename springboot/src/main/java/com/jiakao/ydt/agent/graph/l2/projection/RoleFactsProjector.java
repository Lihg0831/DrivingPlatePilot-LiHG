package com.jiakao.ydt.agent.graph.l2.projection;

import com.jiakao.ydt.agent.assembly.AggregateLabelCatalog;
import com.jiakao.ydt.agent.graph.l2.ConditionalKnowledgeSearchNode;
import com.jiakao.ydt.agent.graph.l2.ToolResultProjector;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Role fact projection (COACH / SCHOOL / ADMIN v1 fact bundles).
 */
public final class RoleFactsProjector {

    public ToolResultProjector.DistilledFacts project(
            String roleCode,
            RoleAgentFactBundle bundle,
            ConditionalKnowledgeSearchNode.Result ragResult,
            boolean distillEnabled) {
        Objects.requireNonNull(bundle, "bundle");

        Map<String, Object> fields = new LinkedHashMap<>();
        boolean anyTruncated = false;

        fields.put("analysisType", bundle.analysisType().name());

        if (!bundle.studentRisks().isEmpty()) {
            List<Map<String, Object>> riskList = new ArrayList<>();
            for (RoleAgentFactRows.CoachStudentRiskRow row : bundle.studentRisks()) {
                Map<String, Object> entry = new LinkedHashMap<>();
                ProjectionSanitizer.putIfNotBlank(
                        entry, "displayName", ProjectionSanitizer.sanitizePlain(row.displayName(), distillEnabled));
                ProjectionSanitizer.putIfNotNull(
                        entry, "learningStage", row.learningStage() == null ? null : String.valueOf(row.learningStage()));
                ProjectionSanitizer.putIfNotNull(
                        entry, "lastAppointmentAt", row.lastAppointmentAt() == null ? null : row.lastAppointmentAt().toString());
                ProjectionSanitizer.putIfNotNull(
                        entry, "lastTrainingDate", row.lastTrainingDate() == null ? null : row.lastTrainingDate().toString());
                ProjectionSanitizer.putIfNotBlank(entry, "latestTrainingSubject", row.latestTrainingSubject());
                ProjectionSanitizer.putIfNotNull(
                        entry, "latestMockScore", row.latestMockScore() == null ? null : String.valueOf(row.latestMockScore()));
                ProjectionSanitizer.putIfNotBlank(entry, "latestExamStatus", row.latestExamStatus());
                entry.put("coachAssigned", String.valueOf(row.coachAssigned()));
                riskList.add(Collections.unmodifiableMap(entry));
            }
            fields.put("studentRisks", List.copyOf(riskList));
        }

        if (!bundle.coachLoads().isEmpty()) {
            List<Map<String, Object>> loadList = new ArrayList<>();
            for (RoleAgentFactRows.CoachLoadRow row : bundle.coachLoads()) {
                Map<String, Object> entry = new LinkedHashMap<>();
                ProjectionSanitizer.putIfNotBlank(
                        entry, "displayName", ProjectionSanitizer.sanitizePlain(row.displayName(), distillEnabled));
                entry.put("studentCount", String.valueOf(row.studentCount()));
                entry.put("upcomingAppointmentCount", String.valueOf(row.upcomingAppointmentCount()));
                entry.put("trainingCount", String.valueOf(row.trainingCount()));
                loadList.add(Collections.unmodifiableMap(entry));
            }
            fields.put("coachLoads", List.copyOf(loadList));
        }

        if (!bundle.theoryPractice().isEmpty()) {
            List<Map<String, Object>> theoryList = new ArrayList<>();
            for (RoleAgentFactRows.TheoryPracticeRow row : bundle.theoryPractice()) {
                Map<String, Object> entry = new LinkedHashMap<>();
                ProjectionSanitizer.putIfNotBlank(
                        entry, "displayName", ProjectionSanitizer.sanitizePlain(row.displayName(), distillEnabled));
                ProjectionSanitizer.putIfNotNull(entry, "subject", row.subject() == null ? null : String.valueOf(row.subject()));
                entry.put("attempts", String.valueOf(row.attempts()));
                ProjectionSanitizer.putIfNotNull(
                        entry, "averageScore", ProjectionSanitizer.verbatimDecimal(row.averageScore()));
                ProjectionSanitizer.putIfNotNull(
                        entry, "latestScore", row.latestScore() == null ? null : String.valueOf(row.latestScore()));
                ProjectionSanitizer.putIfNotNull(
                        entry, "passRate", ProjectionSanitizer.verbatimDecimal(row.passRate()));
                entry.put("wrongQuestionCount", String.valueOf(row.wrongQuestionCount()));
                if (row.wrongBookQuestionCount() > 0) {
                    entry.put("wrongBookQuestionCount", String.valueOf(row.wrongBookQuestionCount()));
                }
                theoryList.add(Collections.unmodifiableMap(entry));
            }
            fields.put("theoryPractice", List.copyOf(theoryList));
        }

        if (!bundle.coachReviews().isEmpty()) {
            List<Map<String, Object>> reviewList = new ArrayList<>();
            for (RoleAgentFactRows.CoachReviewRow row : bundle.coachReviews()) {
                Map<String, Object> entry = new LinkedHashMap<>();
                ProjectionSanitizer.putIfNotBlank(
                        entry, "displayName", ProjectionSanitizer.sanitizePlain(row.displayName(), distillEnabled));
                entry.put("reviewCount", String.valueOf(row.reviewCount()));
                ProjectionSanitizer.putIfNotNull(
                        entry, "averageCoachStars", ProjectionSanitizer.verbatimDecimal(row.averageCoachStars()));
                ProjectionSanitizer.putIfNotNull(
                        entry, "recentAverageCoachStars", ProjectionSanitizer.verbatimDecimal(row.recentAverageCoachStars()));
                reviewList.add(Collections.unmodifiableMap(entry));
            }
            fields.put("coachReviews", List.copyOf(reviewList));
        }

        if (!bundle.aggregates().isEmpty()) {
            List<Map<String, Object>> aggList = new ArrayList<>();
            for (RoleAgentFactRows.AggregateRow row : bundle.aggregates()) {
                if (row == null) {
                    continue;
                }
                Map<String, Object> entry = new LinkedHashMap<>();
                ProjectionSanitizer.putIfNotBlank(
                        entry, "displayLabel", AggregateLabelCatalog.displayAggregateNameForDashboard(row));
                ProjectionSanitizer.putIfNotBlank(entry, "category", row.category());
                ProjectionSanitizer.putIfNotBlank(entry, "value", row.value());
                entry.put("count", String.valueOf(row.count()));
                aggList.add(Collections.unmodifiableMap(entry));
            }
            fields.put("aggregates", List.copyOf(aggList));
        }

        List<ToolResultProjector.DistilledSnippet> snippets =
                ProjectionSanitizer.projectRagSnippets(ragResult, distillEnabled);
        for (ToolResultProjector.DistilledSnippet snippet : snippets) {
            anyTruncated |= snippet.truncated();
        }
        List<String> caveats = ProjectionSanitizer.sanitizeCaveats(bundle.caveats(), distillEnabled);
        String promptText = ProjectionSanitizer.renderPromptText(
                roleCode, bundle.dataAsOf(), fields, snippets, caveats);

        return new ToolResultProjector.DistilledFacts(
                roleCode,
                distillEnabled,
                anyTruncated,
                bundle.dataAsOf(),
                fields,
                snippets,
                caveats,
                promptText);
    }
}
