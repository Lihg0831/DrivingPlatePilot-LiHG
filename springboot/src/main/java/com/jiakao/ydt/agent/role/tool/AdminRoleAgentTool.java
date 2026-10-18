package com.jiakao.ydt.agent.role.tool;

import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactReader;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import org.springframework.stereotype.Component;

/** Fixed aggregate-only administrator fact Tool. */
@Component
public class AdminRoleAgentTool implements RoleAgentTool {

    private final RoleAgentFactReader reader;

    public AdminRoleAgentTool(RoleAgentFactReader reader) {
        this.reader = reader;
    }

    @Override
    public String name() {
        return "ADMIN_FACTS";
    }

    @Override
    public RoleAgentType owner() {
        return RoleAgentType.ADMIN_GOVERNANCE;
    }

    @Override
    public RoleAgentFactBundle execute(RoleAgentToolContext context) {
        return reader.read(context.scope(), context.analysisType(), context.periodDays(),
                context.factCutoffAt());
    }
}
