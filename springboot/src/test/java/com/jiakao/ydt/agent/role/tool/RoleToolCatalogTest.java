package com.jiakao.ydt.agent.role.tool;

import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactReader;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.agent.role.scope.AgentScope;
import com.jiakao.ydt.common.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.lang.reflect.Constructor;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RoleToolCatalogTest {

    @Test
    void definitionValidatesNameAndOwner() {
        assertThatThrownBy(() -> new RoleToolDefinition(null, RoleAgentType.COACH_TEACHING))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RoleToolDefinition("  ", RoleAgentType.COACH_TEACHING))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RoleToolDefinition("COACH_READINESS", null))
                .isInstanceOf(NullPointerException.class);

        RoleToolDefinition def = new RoleToolDefinition("COACH_READINESS", RoleAgentType.COACH_TEACHING);
        assertThat(def.legacyFact()).isFalse();
    }

    @Test
    void catalogMatchesEveryAnalysisTypeToolAndExposesImmutableNames() {
        Map<String, RoleAgentType> expected = new LinkedHashMap<>();
        for (RoleAgentAnalysisType analysis : RoleAgentAnalysisType.values()) {
            expected.put(analysis.factToolName(), analysis.roleAgentType());
            for (String fixedTool : analysis.fixedToolNames()) {
                expected.put(fixedTool, analysis.roleAgentType());
            }
        }

        assertThat(RoleToolCatalog.names()).hasSize(14);
        assertThat(RoleToolCatalog.names()).containsExactlyInAnyOrderElementsOf(expected.keySet());
        assertThatThrownBy(() -> RoleToolCatalog.names().add("EXTRA"))
                .isInstanceOf(UnsupportedOperationException.class);

        for (Map.Entry<String, RoleAgentType> entry : expected.entrySet()) {
            RoleToolDefinition def = RoleToolCatalog.require(entry.getKey());
            assertThat(def.owner()).isEqualTo(entry.getValue());
        }

        assertThat(RoleToolCatalog.find("UNKNOWN")).isEmpty();
        assertThat(RoleToolCatalog.find(null)).isEmpty();
        assertThatThrownBy(() -> RoleToolCatalog.require("UNKNOWN"))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void registryReaderConstructorIsAutowiredAndRegistersAllFourteenCatalogTools() throws Exception {
        Constructor<RoleAgentToolRegistry> readerCtor =
                RoleAgentToolRegistry.class.getConstructor(RoleAgentFactReader.class);
        Constructor<RoleAgentToolRegistry> listCtor =
                RoleAgentToolRegistry.class.getConstructor(List.class);

        assertThat(readerCtor.isAnnotationPresent(Autowired.class)).isTrue();
        assertThat(listCtor.isAnnotationPresent(Autowired.class)).isFalse();

        RoleAgentFactReader reader = mock(RoleAgentFactReader.class);
        RoleAgentToolRegistry registry = new RoleAgentToolRegistry(reader);

        assertThat(registry.names()).containsExactlyInAnyOrderElementsOf(RoleToolCatalog.names());
    }

    @Test
    void catalogBackedToolsDelegateToFactReaderAccordingToDefinition() {
        RoleAgentFactReader reader = mock(RoleAgentFactReader.class);
        LocalDateTime cutoff = LocalDateTime.of(2026, 8, 20, 8, 0);
        RoleAgentFactBundle expected = new RoleAgentFactBundle(
                RoleAgentAnalysisType.EXAM_READINESS,
                List.of(), List.of(), List.of(), List.of(), cutoff);
        when(reader.read(any(), any(), any(), anyInt(), anyBoolean(), any(LocalDateTime.class)))
                .thenReturn(expected);
        when(reader.read(any(AgentScope.class), any(RoleAgentAnalysisType.class), anyInt(), any(LocalDateTime.class)))
                .thenReturn(expected);

        RoleAgentToolRegistry registry = new RoleAgentToolRegistry(reader);

        AgentScope coachScope = new AgentScope(RoleAgentType.COACH_TEACHING, 11L, 31L, "教练范围");
        RoleAgentToolContext fixedCtx = new RoleAgentToolContext(
                coachScope, RoleAgentAnalysisType.EXAM_READINESS, 30, true, cutoff);
        assertThat(registry.require("COACH_READINESS").execute(fixedCtx)).isSameAs(expected);
        verify(reader).read("COACH_READINESS", coachScope, RoleAgentAnalysisType.EXAM_READINESS, 30, true, cutoff);

        AgentScope adminScope = new AgentScope(RoleAgentType.ADMIN_GOVERNANCE, null, null, "平台聚合范围");
        RoleAgentToolContext legacyCtx = new RoleAgentToolContext(
                adminScope, RoleAgentAnalysisType.PLATFORM_PULSE, 30, false, cutoff);
        assertThat(registry.require("ADMIN_FACTS").execute(legacyCtx)).isSameAs(expected);
        verify(reader).read(adminScope, RoleAgentAnalysisType.PLATFORM_PULSE, 30, cutoff);
    }
}
