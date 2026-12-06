package com.jiakao.ydt.dto.aihistory;

/**
 * Admin-only model configuration audit metadata attached to {@link AiAgentRunDetail} (SPEC-01 FR-01-08).
 *
 * <p>Never populated for non-ADMIN roles (STUDENT/COACH/SCHOOL) so internal base URLs and
 * configuration revisions are not exposed to ordinary users.</p>
 */
public record AiAgentRunModelAudit(
        String scopeCode,
        Integer globalRevision,
        Integer roleRevision,
        String baseUrl,
        String configSource) {
}
