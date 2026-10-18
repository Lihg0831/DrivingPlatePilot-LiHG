package com.jiakao.ydt.agent.role.tool;

import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.model.RoleAgentType;

/** A fixed, read-only fact Tool owned by exactly one role-Agent profile. */
public interface RoleAgentTool {

    String name();

    RoleAgentType owner();

    RoleAgentFactBundle execute(RoleAgentToolContext context);
}
