package com.jiakao.ydt.agent.role.profile;

import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RoleAgentProfileRegistryTest {

    private final RoleAgentProfileRegistry registry = new RoleAgentProfileRegistry();

    @Test
    void exposesExactlyTheThreeFixedAnalysesForEachRole() {
        assertThat(registry.profileFor(RoleAgentType.COACH_TEACHING))
                .isEqualTo(new RoleAgentProfile(RoleAgentType.COACH_TEACHING,
                        List.of(RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                                RoleAgentAnalysisType.TEACHING_PLAN,
                                RoleAgentAnalysisType.EXAM_READINESS), "COACH_FACTS"));
        assertThat(registry.profileFor(RoleAgentType.SCHOOL_OPERATION))
                .isEqualTo(new RoleAgentProfile(RoleAgentType.SCHOOL_OPERATION,
                        List.of(RoleAgentAnalysisType.OPERATIONS_PULSE,
                                RoleAgentAnalysisType.COACH_LOAD_REVIEW,
                                RoleAgentAnalysisType.STUDENT_PROGRESS_RISK), "SCHOOL_FACTS"));
        assertThat(registry.profileFor(RoleAgentType.ADMIN_GOVERNANCE))
                .isEqualTo(new RoleAgentProfile(RoleAgentType.ADMIN_GOVERNANCE,
                        List.of(RoleAgentAnalysisType.PLATFORM_PULSE,
                                RoleAgentAnalysisType.DATA_QUALITY_REVIEW,
                                RoleAgentAnalysisType.AI_GOVERNANCE_REVIEW), "ADMIN_FACTS"));
    }

    @Test
    void profilesDeriveFactToolAliasesFromTheCanonicalAnalysisDirectory() throws IOException {
        for (RoleAgentType agentType : RoleAgentType.values()) {
            RoleAgentAnalysisType canonicalAnalysis = RoleAgentAnalysisType.forAgent(agentType).get(0);

            assertThat(registry.profileFor(agentType).factToolName())
                    .isEqualTo(canonicalAnalysis.factToolName());
            assertThat(registry.profileFor(agentType).allowedToolNames())
                    .contains(canonicalAnalysis.factToolName());
        }

        Path source = Path.of("src/main/java/com/jiakao/ydt/agent/role/profile/RoleAgentProfileRegistry.java");
        String registrySource = Files.readString(source);
        assertThat(registrySource)
                .doesNotContain("\"COACH_FACTS\"")
                .doesNotContain("\"SCHOOL_FACTS\"")
                .doesNotContain("\"ADMIN_FACTS\"");
    }

    @Test
    void acceptsOnlyAnAnalysisOwnedByTheSelectedProfile() {
        RoleAgentProfile coach = registry.profileFor(RoleAgentType.COACH_TEACHING);

        assertThat(registry.requireAnalysis(coach, " teaching_plan "))
                .isEqualTo(RoleAgentAnalysisType.TEACHING_PLAN);
        assertThatThrownBy(() -> registry.requireAnalysis(coach, "OPERATIONS_PULSE"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不允许");
        assertThatThrownBy(() -> registry.requireAnalysis(coach, "not_a_real_analysis"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不允许");
    }

    @Test
    void profileAnalysisListsAreImmutable() {
        RoleAgentProfile profile = registry.profileFor(RoleAgentType.ADMIN_GOVERNANCE);

        assertThatThrownBy(() -> profile.analyses().add(RoleAgentAnalysisType.PLATFORM_PULSE))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void rejectsProfilesThatDoNotMatchTheCanonicalRoleTasksAndTool() {
        assertThatThrownBy(() -> new RoleAgentProfile(
                RoleAgentType.COACH_TEACHING,
                List.of(RoleAgentAnalysisType.STUDENT_RISK_REVIEW),
                "COACH_FACTS"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RoleAgentProfile(
                RoleAgentType.COACH_TEACHING,
                List.of(RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                        RoleAgentAnalysisType.TEACHING_PLAN,
                        RoleAgentAnalysisType.STUDENT_RISK_REVIEW),
                "COACH_FACTS"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RoleAgentProfile(
                RoleAgentType.COACH_TEACHING,
                RoleAgentAnalysisType.forAgent(RoleAgentType.COACH_TEACHING),
                "SCHOOL_FACTS"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsMissingAgentTypeWithAControlledAuthorizationError() {
        assertThatThrownBy(() -> registry.profileFor(null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("未授权");
    }
}
