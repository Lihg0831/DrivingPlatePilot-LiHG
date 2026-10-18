package com.jiakao.ydt.agent.role.tool;

import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactReader;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import org.springframework.stereotype.Component;

/** Read-only administrator onboarding Tool. */
@Component
public final class AdminOnboardingTool implements RoleAgentTool {

    public static final String NAME = "ADMIN_ONBOARDING";

    private final RoleAgentFactReader reader;

    public AdminOnboardingTool(RoleAgentFactReader reader) {
        this.reader = reader;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public RoleAgentType owner() {
        return RoleAgentType.ADMIN_GOVERNANCE;
    }

    @Override
    public RoleAgentFactBundle execute(RoleAgentToolContext context) {
        return reader.read(NAME, context.scope(), context.analysisType(),
                context.periodDays(), context.retry(), context.factCutoffAt());
    }
}
