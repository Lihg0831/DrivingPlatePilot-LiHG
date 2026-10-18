package com.jiakao.ydt.agent.role.tool;

import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactReader;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import org.springframework.stereotype.Component;

/** Read-only coach readiness Tool. */
@Component
public final class CoachReadinessTool implements RoleAgentTool {

    public static final String NAME = "COACH_READINESS";

    private final RoleAgentFactReader reader;

    public CoachReadinessTool(RoleAgentFactReader reader) {
        this.reader = reader;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public RoleAgentType owner() {
        return RoleAgentType.COACH_TEACHING;
    }

    @Override
    public RoleAgentFactBundle execute(RoleAgentToolContext context) {
        return reader.read(NAME, context.scope(), context.analysisType(),
                context.periodDays(), context.retry(), context.factCutoffAt());
    }
}
