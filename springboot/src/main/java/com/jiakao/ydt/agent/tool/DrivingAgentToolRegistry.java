package com.jiakao.ydt.agent.tool;

import com.jiakao.ydt.agent.model.DrivingAgentStep;
import com.jiakao.ydt.common.exception.BusinessException;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Whitelist registry for internal Agent Tools.
 */
@Component
public class DrivingAgentToolRegistry {

    private static final List<String> ID_OVERRIDE_KEYS = List.of("userid", "targetuserid", "studentid");
    private final Map<String, DrivingAgentTool> tools;

    public DrivingAgentToolRegistry(List<DrivingAgentTool> tools) {
        Map<String, DrivingAgentTool> registered = new LinkedHashMap<>();
        for (DrivingAgentTool tool : tools == null ? List.<DrivingAgentTool>of() : tools) {
            if (tool == null || tool.name() == null || tool.name().isBlank()) {
                throw new IllegalArgumentException("Tool name is required");
            }
            String name = tool.name().trim();
            if (registered.put(name, tool) != null) {
                throw new IllegalArgumentException("Duplicate Tool: " + name);
            }
        }
        this.tools = Map.copyOf(registered);
    }

    /** 已注册的 Tool 名称只读视图（不可变），供启动期图注册表校验使用。 */
    public Set<String> names() {
        return tools.keySet();
    }

    /**
     * 取已注册的 Tool（只读查询，不执行）。
     *
     * @throws BusinessException 名称为空或未注册
     */
    public DrivingAgentTool require(String name) {
        String normalized = name == null ? null : name.trim();
        DrivingAgentTool tool = normalized == null || normalized.isEmpty() ? null : tools.get(normalized);
        if (tool == null) {
            throw new BusinessException("未知 Tool");
        }
        return tool;
    }

    public Object execute(DrivingAgentStep step, DrivingAgentToolContext context) {
        Objects.requireNonNull(step, "step");
        Objects.requireNonNull(context, "context");
        rejectIdentityOverride(step.getInput());
        DrivingAgentTool tool = tools.get(step.getTool());
        if (tool == null) {
            throw new BusinessException("未知 Tool: " + step.getTool());
        }
        return tool.execute(new DrivingAgentToolContext(context.user(), context.request(), step.getInput()));
    }

    private void rejectIdentityOverride(Map<String, Object> input) {
        if (input == null) {
            return;
        }
        input.keySet().stream()
                .filter(Objects::nonNull)
                .map(key -> Map.entry(key,
                        key.replace("_", "").replace("-", "").toLowerCase(Locale.ROOT)))
                .filter(entry -> ID_OVERRIDE_KEYS.contains(entry.getValue()))
                .findFirst()
                .ifPresent(entry -> {
                    throw new BusinessException("Tool 输入禁止覆盖当前用户身份: " + entry.getKey());
                });
    }
}
