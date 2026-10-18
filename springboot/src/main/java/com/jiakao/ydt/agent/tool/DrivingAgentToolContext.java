package com.jiakao.ydt.agent.tool;

import com.jiakao.ydt.agent.model.DrivingAgentRequest;
import com.jiakao.ydt.security.SecurityUser;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Internal Tool context. The current user is supplied by the security layer;
 * no request field can replace this identity.
 */
public record DrivingAgentToolContext(
        SecurityUser user,
        DrivingAgentRequest request,
        Map<String, Object> inputs
) {

    public DrivingAgentToolContext {
        user = Objects.requireNonNull(user, "user");
        if (user.getId() == null) {
            throw new IllegalArgumentException("当前用户身份缺少 id");
        }
        request = Objects.requireNonNull(request, "request");
        inputs = Map.copyOf(new LinkedHashMap<>(inputs == null ? Map.of() : inputs));
    }

    public Long userId() {
        return user.getId();
    }
}
