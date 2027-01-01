package com.jiakao.ydt.agent.graph.runtime;

import com.jiakao.ydt.agent.modelconfig.ResolvedAgentModelConfig;
import com.jiakao.ydt.config.AiAgentProperties;
import com.jiakao.ydt.finops.model.FinopsTierLevel;
import com.jiakao.ydt.finops.service.FinopsModelTierRouter;

import java.util.Objects;

/**
 * SPEC-04 FR-04-08 / §15 / T4-10：节点级模型分层策略。
 *
 * <p>核心不变量：</p>
 * <ul>
 *   <li>只有 {@link NodeRole#ROUTER} 节点在开启模型分层且该角色配置了路由模型时，才允许切换到更轻量的路由模型；</li>
 *   <li>{@link NodeRole#EXPERT} 与 {@link NodeRole#AUTHOR} 始终使用本次任务锁定的高质量模型；</li>
 *   <li>即使启用分层，也严格保持相同的 {@code provider}、{@code baseUrl}、{@code apiKey}、
 *       {@code apiKeyBoundOrigin} 与配置修订号（{@code globalRevision}/{@code roleRevision}）；</li>
 *   <li><strong>严禁</strong>在某模型调用失败时自动切换到其他供应商。</li>
 * </ul>
 */
public final class AgentModelTieringPolicy {

    public enum NodeRole {
        ROUTER,
        EXPERT,
        AUTHOR
    }

    public record TieringDecision(
            String effectiveModelName,
            String pinnedModelName,
            boolean tiered,
            NodeRole nodeRole,
            ResolvedAgentModelConfig pinnedConfig) {

        /**
         * 返回本节点实际使用的 {@link ResolvedAgentModelConfig}。
         * 未发生分层时直接返回原锁定快照；发生分层时仅替换 {@code modelName}，
         * 其余所有供应商、网关、密钥、来源与修订字段逐字保持不变。
         */
        public ResolvedAgentModelConfig toEffectiveConfig() {
            if (!tiered) {
                return pinnedConfig;
            }
            return new ResolvedAgentModelConfig(
                    pinnedConfig.scope(),
                    pinnedConfig.provider(),
                    pinnedConfig.baseUrl(),
                    effectiveModelName,
                    pinnedConfig.apiKey(),
                    pinnedConfig.apiKeyFingerprint(),
                    pinnedConfig.apiKeyBoundOrigin(),
                    pinnedConfig.globalRevision(),
                    pinnedConfig.roleRevision(),
                    pinnedConfig.keyVersion(),
                    pinnedConfig.source());
        }
    }

    public TieringDecision resolve(ResolvedAgentModelConfig pinned,
                                   AiAgentProperties.Graph.ModelTiering tiering,
                                   String roleCode,
                                   NodeRole nodeRole) {
        Objects.requireNonNull(pinned, "pinned");
        Objects.requireNonNull(nodeRole, "nodeRole");

        String pinnedModel = pinned.modelName();
        String effectiveModel = resolveModelName(pinnedModel, tiering, roleCode, nodeRole);
        boolean tiered = !Objects.equals(effectiveModel, pinnedModel);
        return new TieringDecision(effectiveModel, pinnedModel, tiered, nodeRole, pinned);
    }

    /**
     * 仅解析同供应商下的节点级有效模型名（{@link NodeRole#ROUTER} 在开启分层且该角色配置了路由模型时
     * 返回路由模型名，否则返回原锁定模型名；若未配置显式路由模型且为 Gemini 族，委托给 {@link FinopsModelTierRouter}）。
     */
    public String resolveModelName(String pinnedModelName,
                                   AiAgentProperties.Graph.ModelTiering tiering,
                                   String roleCode,
                                   NodeRole nodeRole) {
        return resolveModelName(pinnedModelName, null, tiering, roleCode, nodeRole, null);
    }

    public String resolveModelName(String pinnedModelName,
                                   String baseUrl,
                                   AiAgentProperties.Graph.ModelTiering tiering,
                                   String roleCode,
                                   NodeRole nodeRole,
                                   FinopsModelTierRouter finopsRouter) {
        Objects.requireNonNull(nodeRole, "nodeRole");
        if (nodeRole != NodeRole.ROUTER || tiering == null || !tiering.isEnabled()) {
            return pinnedModelName;
        }
        String routerOverride = tiering.routerModelFor(roleCode);
        if (routerOverride != null && !routerOverride.isBlank() && !routerOverride.equals(pinnedModelName)) {
            return routerOverride;
        }
        if (finopsRouter != null) {
            return finopsRouter.resolveModelNameForTier(pinnedModelName, baseUrl, FinopsTierLevel.LIGHT);
        }
        return pinnedModelName;
    }

    /**
     * FR-04-08 / AC-04-10：单模型调用失败时禁止自动切换至其他供应商。
     */
    public boolean allowProviderSwitchOnFailure() {
        return false;
    }
}
