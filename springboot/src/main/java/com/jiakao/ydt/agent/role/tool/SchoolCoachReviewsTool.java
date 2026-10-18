package com.jiakao.ydt.agent.role.tool;

import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactReader;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import org.springframework.stereotype.Component;

/** Read-only school coach reviews Tool. */
@Component
public final class SchoolCoachReviewsTool implements RoleAgentTool {

    public static final String NAME = "SCHOOL_COACH_REVIEWS";

    private final RoleAgentFactReader reader;

    public SchoolCoachReviewsTool(RoleAgentFactReader reader) {
        this.reader = reader;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public RoleAgentType owner() {
        return RoleAgentType.SCHOOL_OPERATION;
    }

    @Override
    public RoleAgentFactBundle execute(RoleAgentToolContext context) {
        return reader.read(NAME, context.scope(), context.analysisType(),
                context.periodDays(), context.retry(), context.factCutoffAt());
    }
}
