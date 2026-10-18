package com.jiakao.ydt.agent.role.scope;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.security.SecurityUser;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AgentScopeResolverTest {

    private SysCoachMapper coachMapper;
    private SysSchoolMapper schoolMapper;
    private AgentScopeResolver resolver;

    @BeforeEach
    void setUp() {
        coachMapper = mock(SysCoachMapper.class);
        schoolMapper = mock(SysSchoolMapper.class);
        resolver = new AgentScopeResolver(coachMapper, schoolMapper);
    }

    @Test
    void resolvesCoachOnlyWhenItsProfileAndJwtSchoolMatchAnActiveSchool() {
        when(coachMapper.selectOne(any())).thenReturn(coach(301L, 101L, 11L));
        when(schoolMapper.selectById(11L)).thenReturn(school(11L, 501L, 1));

        AgentScope scope = resolver.resolve(user(101L, "COACH", 11L, true));

        assertThat(scope).isEqualTo(new AgentScope(
                RoleAgentType.COACH_TEACHING, 11L, 301L, "本人名下且同校的报名学员"));
        ArgumentCaptor<LambdaQueryWrapper<SysCoach>> query = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(coachMapper).selectOne(query.capture());
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new MybatisConfiguration(), "role-agent-scope-test"), SysCoach.class);
        assertThat(query.getValue().getSqlSegment()).contains("user_id");
        assertThat(query.getValue().getParamNameValuePairs().values()).contains(101L);
        verify(schoolMapper).selectById(11L);
    }

    @Test
    void failsClosedWhenCoachSchoolDoesNotMatchJwtScope() {
        when(coachMapper.selectOne(any())).thenReturn(coach(301L, 101L, 12L));
        when(schoolMapper.selectById(11L)).thenReturn(school(11L, 501L, 1));

        assertThatThrownBy(() -> resolver.resolve(user(101L, "COACH", 11L, true)))
                .isInstanceOf(ScopeUnavailableException.class)
                .hasMessageContaining("SCOPE_UNAVAILABLE");
    }

    @Test
    void failsClosedForDisabledCoachOrInactiveSchool() {
        when(coachMapper.selectOne(any())).thenReturn(coach(301L, 101L, 11L));
        when(schoolMapper.selectById(11L)).thenReturn(school(11L, 501L, 0));

        assertThatThrownBy(() -> resolver.resolve(user(101L, "COACH", 11L, false)))
                .isInstanceOf(ScopeUnavailableException.class);
        assertThatThrownBy(() -> resolver.resolve(user(101L, "COACH", 11L, true)))
                .isInstanceOf(ScopeUnavailableException.class);
    }

    @Test
    void failsClosedForNonCanonicalNonzeroSchoolStatuses() {
        for (int status : java.util.List.of(2, -1)) {
            when(coachMapper.selectOne(any())).thenReturn(coach(301L, 101L, 11L));
            when(schoolMapper.selectById(11L)).thenReturn(school(11L, 101L, status));

            assertThatThrownBy(() -> resolver.resolve(user(101L, "COACH", 11L, true)))
                    .as("coach status %s", status)
                    .isInstanceOf(ScopeUnavailableException.class);
            assertThatThrownBy(() -> resolver.resolve(user(101L, "SCHOOL", 11L, true)))
                    .as("school status %s", status)
                    .isInstanceOf(ScopeUnavailableException.class);
        }
    }

    @Test
    void resolvesSchoolOnlyWhenTheSchoolBelongsToTheCurrentUserAndIsActive() {
        when(schoolMapper.selectById(21L)).thenReturn(school(21L, 201L, 1));

        AgentScope scope = resolver.resolve(user(201L, "SCHOOL", 21L, true));

        assertThat(scope).isEqualTo(new AgentScope(
                RoleAgentType.SCHOOL_OPERATION, 21L, null, "本驾校教练与报名学员"));
        verify(coachMapper, never()).selectOne(any());
        verify(schoolMapper).selectById(21L);
    }

    @Test
    void failsClosedWhenSchoolDoesNotBelongToTheCurrentUserOrIsNotActive() {
        when(schoolMapper.selectById(21L)).thenReturn(school(21L, 202L, 1));

        assertThatThrownBy(() -> resolver.resolve(user(201L, "SCHOOL", 21L, true)))
                .isInstanceOf(ScopeUnavailableException.class);

        when(schoolMapper.selectById(21L)).thenReturn(school(21L, 201L, 0));
        assertThatThrownBy(() -> resolver.resolve(user(201L, "SCHOOL", 21L, true)))
                .isInstanceOf(ScopeUnavailableException.class);
    }

    @Test
    void resolvesAdminToAggregateOnlyScopeWithoutMapperLookups() {
        AgentScope scope = resolver.resolve(user(1L, "ADMIN", null, true));

        assertThat(scope).isEqualTo(new AgentScope(
                RoleAgentType.ADMIN_GOVERNANCE, null, null, "平台聚合数据（不含个人明细）"));
        verify(coachMapper, never()).selectOne(any());
        verify(schoolMapper, never()).selectById(any());
    }

    @Test
    void rejectsUnknownRolesAndMissingAuthenticationContext() {
        assertThatThrownBy(() -> resolver.resolve(user(901L, "STUDENT", null, true)))
                .isInstanceOf(ScopeUnavailableException.class)
                .hasMessageContaining("SCOPE_UNAVAILABLE");
        assertThatThrownBy(() -> resolver.resolve(null))
                .isInstanceOf(ScopeUnavailableException.class)
                .hasMessageContaining("SCOPE_UNAVAILABLE");
    }

    private SecurityUser user(Long id, String role, Long schoolId, boolean enabled) {
        return new SecurityUser(id, "user", "", role, schoolId, enabled);
    }

    private SysCoach coach(Long id, Long userId, Long schoolId) {
        SysCoach value = new SysCoach();
        value.setId(id);
        value.setUserId(userId);
        value.setSchoolId(schoolId);
        return value;
    }

    private SysSchool school(Long id, Long userId, Integer status) {
        SysSchool value = new SysSchool();
        value.setId(id);
        value.setUserId(userId);
        value.setStatus(status);
        return value;
    }
}
