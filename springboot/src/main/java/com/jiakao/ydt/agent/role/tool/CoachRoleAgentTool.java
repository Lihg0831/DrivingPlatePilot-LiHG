package com.jiakao.ydt.agent.role.tool;

import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactReader;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import org.springframework.stereotype.Component;

/** Fixed coach fact Tool. */
@Component
public class CoachRoleAgentTool implements RoleAgentTool {

    private final RoleAgentFactReader reader;

    public CoachRoleAgentTool(RoleAgentFactReader reader) {
        this.reader = reader;
    }

    @Override
    public String name() {
        return "COACH_FACTS";
    }

    @Override
    public RoleAgentType owner() {
        return RoleAgentType.COACH_TEACHING;
    }

    @Override
    public RoleAgentFactBundle execute(RoleAgentToolContext context) {
        return reader.read(context.scope(), context.analysisType(), context.periodDays(),
                context.factCutoffAt());
    }
}
