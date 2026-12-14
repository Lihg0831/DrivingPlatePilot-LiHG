package com.jiakao.ydt.agent.role.service.narrative;

import java.util.Set;

/**
 * 行内单元格校验上下文（SPEC-06 §9.1 / T6-4）。
 */
public final class NarrativeRuleContext {

    private final String cell;
    private final int lineNumber;
    private final String boundName;
    private final String paragraphName;
    private final DeliveryFacts facts;
    private final Set<String> statusTokens;
    private final Integer analysisPeriodDays;
    private final Set<String> knownNamesInCell;

    NarrativeRuleContext(
            String cell,
            int lineNumber,
            String boundName,
            String paragraphName,
            DeliveryFacts facts,
            Set<String> statusTokens,
            Integer analysisPeriodDays) {
        this.cell = cell == null ? "" : cell;
        this.lineNumber = lineNumber;
        this.boundName = boundName;
        this.paragraphName = paragraphName;
        this.facts = facts;
        this.statusTokens = statusTokens == null ? Set.of() : statusTokens;
        this.analysisPeriodDays = analysisPeriodDays;
        this.knownNamesInCell = facts.knownNamesIn(this.cell);
    }

    public String cell() {
        return cell;
    }

    public int lineNumber() {
        return lineNumber;
    }

    public String boundName() {
        return boundName;
    }

    public String paragraphName() {
        return paragraphName;
    }

    DeliveryFacts facts() {
        return facts;
    }

    public Set<String> statusTokens() {
        return statusTokens;
    }

    public Integer analysisPeriodDays() {
        return analysisPeriodDays;
    }

    public Set<String> knownNamesInCell() {
        return knownNamesInCell;
    }

    public String effectiveName() {
        return knownNamesInCell.size() == 1
                ? knownNamesInCell.iterator().next()
                : (boundName != null ? boundName : paragraphName);
    }
}
