package com.jiakao.ydt.agent.role.facts;

import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Bounded fact payload passed from read-only Tools to the role-Agent runtime. */
public record RoleAgentFactBundle(
        RoleAgentAnalysisType analysisType,
        List<RoleAgentFactRows.CoachStudentRiskRow> studentRisks,
        List<RoleAgentFactRows.CoachLoadRow> coachLoads,
        List<RoleAgentFactRows.AggregateRow> aggregates,
        List<RoleAgentFactRows.TheoryPracticeRow> theoryPractice,
        List<RoleAgentFactRows.CoachReviewRow> coachReviews,
        List<String> caveats,
        LocalDateTime dataAsOf
) {
    /** Maximum number of display-safe person rows in one fact snapshot. */
    public static final int MAX_PERSON_ROWS = 100;
    public static final int MAX_AGGREGATE_ROWS = 50;
    public static final int MAX_CAVEATS = 10;
    public static final String PERSON_ROW_LIMIT_CAVEAT =
            "人员事实超过安全上限，已截取，仅保留前" + MAX_PERSON_ROWS + "条。";

    public RoleAgentFactBundle {
        analysisType = Objects.requireNonNull(analysisType, "analysisType");
        List<RoleAgentFactRows.CoachStudentRiskRow> rawStudentRisks =
                List.copyOf(studentRisks == null ? List.of() : studentRisks);
        List<RoleAgentFactRows.CoachLoadRow> rawCoachLoads =
                List.copyOf(coachLoads == null ? List.of() : coachLoads);
        List<RoleAgentFactRows.AggregateRow> rawAggregates =
                List.copyOf(aggregates == null ? List.of() : aggregates);
        RoleAgentAggregateNormalizer.Result normalizedAggregates =
                RoleAgentAggregateNormalizer.normalize(rawAggregates, MAX_AGGREGATE_ROWS);
        boolean aggregateTruncated = normalizedAggregates.truncated();
        aggregates = normalizedAggregates.rows();
        List<RoleAgentFactRows.TheoryPracticeRow> rawTheoryPractice =
                List.copyOf(theoryPractice == null ? List.of() : theoryPractice);
        List<RoleAgentFactRows.CoachReviewRow> rawCoachReviews =
                List.copyOf(coachReviews == null ? List.of() : coachReviews);

        long rawPersonRows = (long) rawStudentRisks.size() + rawCoachLoads.size()
                + rawTheoryPractice.size() + rawCoachReviews.size();
        int remaining = MAX_PERSON_ROWS;
        studentRisks = takePersonRows(rawStudentRisks, remaining);
        remaining -= studentRisks.size();
        coachLoads = takePersonRows(rawCoachLoads, remaining);
        remaining -= coachLoads.size();
        theoryPractice = takePersonRows(rawTheoryPractice, remaining);
        remaining -= theoryPractice.size();
        coachReviews = takePersonRows(rawCoachReviews, remaining);

        int generatedCaveatCount = (rawPersonRows > MAX_PERSON_ROWS ? 1 : 0) + (aggregateTruncated ? 1 : 0);
        List<String> normalizedCaveats = (caveats == null ? List.<String>of() : caveats).stream()
                .map(caveat -> RoleAgentFactRows.bound(caveat, 256))
                .limit(MAX_CAVEATS - generatedCaveatCount)
                .toList();
        if (rawPersonRows > MAX_PERSON_ROWS) {
            List<String> withLimitCaveat = new ArrayList<>(normalizedCaveats);
            withLimitCaveat.add(PERSON_ROW_LIMIT_CAVEAT);
            caveats = List.copyOf(withLimitCaveat);
        } else {
            caveats = normalizedCaveats;
        }
        if (aggregateTruncated) {
            List<String> withLimitCaveat = new ArrayList<>(caveats);
            withLimitCaveat.add(RoleAgentFactRows.bound(normalizedAggregates.truncationCaveat(), 256));
            caveats = List.copyOf(withLimitCaveat);
        }
    }

    private static <T> List<T> takePersonRows(List<T> rows, int remaining) {
        if (remaining <= 0) {
            return List.of();
        }
        if (rows.size() <= remaining) {
            return rows;
        }
        return List.copyOf(rows.subList(0, remaining));
    }

    public RoleAgentFactBundle(
            RoleAgentAnalysisType analysisType,
            List<RoleAgentFactRows.CoachStudentRiskRow> studentRisks,
            List<RoleAgentFactRows.CoachLoadRow> coachLoads,
            List<RoleAgentFactRows.AggregateRow> aggregates,
            List<String> caveats,
            LocalDateTime dataAsOf) {
        this(analysisType, studentRisks, coachLoads, aggregates, List.of(), List.of(), caveats, dataAsOf);
    }

    public boolean isEmpty() {
        return studentRisks.isEmpty() && coachLoads.isEmpty() && aggregates.isEmpty()
                && theoryPractice.isEmpty() && coachReviews.isEmpty();
    }
}
