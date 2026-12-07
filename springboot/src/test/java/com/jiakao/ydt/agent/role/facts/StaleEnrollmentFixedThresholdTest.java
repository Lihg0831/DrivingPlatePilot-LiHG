package com.jiakao.ydt.agent.role.facts;

import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.scope.AgentScope;
import com.jiakao.ydt.config.AiAgentProperties;
import com.jiakao.ydt.mapper.RoleAgentFactMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * SPEC-02A FR-2A-04 / AC-2A-04:
 * Verifies stale enrollment threshold is fixed by server config (default 90 days, 1..3650),
 * completely decoupled from client periodDays, and exposed via stale_threshold_days.
 */
class StaleEnrollmentFixedThresholdTest {

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-12-07T02:00:00Z"), SHANGHAI);

    @Test
    void staleThresholdConfigDefaultsTo90AndValidatesRange() {
        AiAgentProperties props = new AiAgentProperties();
        assertThat(props.getRoleAgents().getDataQuality().getStaleEnrollmentDays()).isEqualTo(90);

        props.getRoleAgents().getDataQuality().setStaleEnrollmentDays(0);
        assertThatThrownBy(() -> props.getRoleAgents().getDataQuality().validatedStaleEnrollmentDays())
                .isInstanceOf(IllegalArgumentException.class);

        props.getRoleAgents().getDataQuality().setStaleEnrollmentDays(3651);
        assertThatThrownBy(() -> props.getRoleAgents().getDataQuality().validatedStaleEnrollmentDays())
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void adminDataQualityUsesFixedStaleThresholdRegardlessOfPeriodDays() {
        RoleAgentFactMapper mapper = mock(RoleAgentFactMapper.class);
        LocalDateTime now = LocalDateTime.now(FIXED_CLOCK);
        when(mapper.selectAdminDataQuality(any())).thenReturn(List.of(
                new RoleAgentFactRows.AggregateRow("stale_enrollment_total", "all", 6L, now)
        ));
        when(mapper.selectDataQuality(any())).thenReturn(List.of(
                new RoleAgentFactRows.AggregateRow("stale_enrollment_total", "all", 6L, now)
        ));

        AiAgentProperties props = new AiAgentProperties();
        props.getRoleAgents().getDataQuality().setStaleEnrollmentDays(90);
        RoleAgentFactReader reader = new RoleAgentFactReader(mapper, FIXED_CLOCK, props);
        AgentScope adminScope = new AgentScope(
                com.jiakao.ydt.agent.role.model.RoleAgentType.ADMIN_GOVERNANCE, null, null, "全平台");

        LocalDateTime expectedCutoff = now.minusDays(90);
        for (int periodDays : new int[]{7, 30, 90, 365}) {
            RoleAgentFactBundle bundle = reader.read(
                    "ADMIN_DATA_QUALITY", adminScope, RoleAgentAnalysisType.DATA_QUALITY_REVIEW, periodDays, false, now);
            assertThat(bundle.aggregates())
                    .anySatisfy(r -> {
                        assertThat(r.category()).isEqualTo("stale_threshold_days");
                        assertThat(r.count()).isEqualTo(90L);
                    });
        }

        ArgumentCaptor<LocalDateTime> captor = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(mapper, times(4)).selectAdminDataQuality(captor.capture());
        assertThat(captor.getAllValues()).containsOnly(expectedCutoff);

        // Legacy DATA_QUALITY_REVIEW path also uses fixed threshold
        reader.read(adminScope, RoleAgentAnalysisType.DATA_QUALITY_REVIEW, 7, now);
        ArgumentCaptor<LocalDateTime> legacyCaptor = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(mapper).selectDataQuality(legacyCaptor.capture());
        assertThat(legacyCaptor.getValue()).isEqualTo(expectedCutoff);
    }
}
