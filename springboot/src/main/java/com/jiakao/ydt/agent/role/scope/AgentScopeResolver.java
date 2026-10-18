package com.jiakao.ydt.agent.role.scope;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.security.SecurityUser;
import org.springframework.stereotype.Component;

import java.util.Objects;

/** Resolves only the authenticated user's allowed role-Agent data boundary. */
@Component
public class AgentScopeResolver {

    private static final String COACH_LABEL = "本人名下且同校的报名学员";
    private static final String SCHOOL_LABEL = "本驾校教练与报名学员";
    private static final String ADMIN_LABEL = "平台聚合数据（不含个人明细）";

    private final SysCoachMapper coachMapper;
    private final SysSchoolMapper schoolMapper;

    public AgentScopeResolver(SysCoachMapper coachMapper, SysSchoolMapper schoolMapper) {
        this.coachMapper = Objects.requireNonNull(coachMapper, "coachMapper");
        this.schoolMapper = Objects.requireNonNull(schoolMapper, "schoolMapper");
    }

    public AgentScope resolve(SecurityUser user) {
        if (user == null || user.getId() == null || !user.isEnabled()) {
            throw new ScopeUnavailableException("当前登录身份不可用");
        }
        RoleAgentType agentType = resolveAgentType(user.getRoleCode());
        return switch (agentType) {
            case COACH_TEACHING -> resolveCoach(user);
            case SCHOOL_OPERATION -> resolveSchool(user);
            case ADMIN_GOVERNANCE -> new AgentScope(RoleAgentType.ADMIN_GOVERNANCE, null, null, ADMIN_LABEL);
        };
    }

    private AgentScope resolveCoach(SecurityUser user) {
        Long schoolId = user.getSchoolId();
        if (schoolId == null) {
            throw new ScopeUnavailableException("教练档案或驾校关联不可用");
        }
        SysCoach coach = findCoach(user.getId());
        SysSchool school = findSchool(schoolId);
        if (coach == null || coach.getId() == null || school == null
                || !Objects.equals(coach.getSchoolId(), schoolId)
                || !Objects.equals(school.getId(), schoolId)
                || !isActive(school)) {
            throw new ScopeUnavailableException("教练档案或驾校关联不可用");
        }
        return new AgentScope(RoleAgentType.COACH_TEACHING, schoolId, coach.getId(), COACH_LABEL);
    }

    private AgentScope resolveSchool(SecurityUser user) {
        Long schoolId = user.getSchoolId();
        if (schoolId == null) {
            throw new ScopeUnavailableException("驾校档案或归属不可用");
        }
        SysSchool school = findSchool(schoolId);
        if (school == null || !Objects.equals(school.getId(), schoolId)
                || !Objects.equals(school.getUserId(), user.getId()) || !isActive(school)) {
            throw new ScopeUnavailableException("驾校档案或归属不可用");
        }
        return new AgentScope(RoleAgentType.SCHOOL_OPERATION, schoolId, null, SCHOOL_LABEL);
    }

    private RoleAgentType resolveAgentType(String roleCode) {
        try {
            return RoleAgentType.forRole(roleCode);
        } catch (IllegalArgumentException ex) {
            throw new ScopeUnavailableException("当前角色不可用");
        }
    }

    private SysCoach findCoach(Long userId) {
        try {
            return coachMapper.selectOne(new LambdaQueryWrapper<SysCoach>().eq(SysCoach::getUserId, userId));
        } catch (RuntimeException ex) {
            throw new ScopeUnavailableException("教练档案暂不可用");
        }
    }

    private SysSchool findSchool(Long schoolId) {
        try {
            return schoolMapper.selectById(schoolId);
        } catch (RuntimeException ex) {
            throw new ScopeUnavailableException("驾校档案暂不可用");
        }
    }

    private boolean isActive(SysSchool school) {
        return Integer.valueOf(1).equals(school.getStatus());
    }
}
