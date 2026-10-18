package com.jiakao.ydt.agent.role.tool;

import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactReader;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import org.springframework.stereotype.Component;

/** Fixed school fact Tool. */
@Component
public class SchoolRoleAgentTool implements RoleAgentTool {

    private final RoleAgentFactReader reader;

    public SchoolRoleAgentTool(RoleAgentFactReader reader) {
        this.reader = reader;
    }

    @Override
    public String name() {
        return "SCHOOL_FACTS";
    }

    @Override
    public RoleAgentType owner() {
        return RoleAgentType.SCHOOL_OPERATION;
    }

    @Override
    public RoleAgentFactBundle execute(RoleAgentToolContext context) {
        return reader.read(context.scope(), context.analysisType(), context.periodDays(),
                context.factCutoffAt());
    }
}
