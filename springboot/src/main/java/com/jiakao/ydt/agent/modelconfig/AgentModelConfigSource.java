package com.jiakao.ydt.agent.modelconfig;

/**
 * Effective configuration source resolved for a role agent run (SPEC-01 §10.2 / §11).
 */
public enum AgentModelConfigSource {
    ENV,
    GLOBAL,
    ROLE,
    HOME_CHAT,
    RAG_EMBEDDING
}
