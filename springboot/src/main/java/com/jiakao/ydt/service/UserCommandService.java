package com.jiakao.ydt.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.jiakao.ydt.alert.event.StudentCoachAssignedEvent;
import com.jiakao.ydt.chat.event.ChatRelationshipEvent;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.RedisCacheConfig;
import com.jiakao.ydt.controller.UserController;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysRefreshTokenMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.audit.AuditLog;
import com.jiakao.ydt.security.crypto.PiiCryptoService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;

/**
 * 用户管理写路径服务（SPEC-02B FR-2B-02）。
 */
@Service
public class UserCommandService {

    private final SysUserMapper userMapper;
    private final SysCoachMapper coachMapper;
    private final SysStudentMapper studentMapper;
    private final PasswordEncoder passwordEncoder;
    private final ApplicationEventPublisher eventPublisher;
    private final PiiCryptoService piiCryptoService;
    private final SysRefreshTokenMapper refreshTokenMapper;

    @Autowired
    public UserCommandService(
            SysUserMapper userMapper,
            SysCoachMapper coachMapper,
            SysStudentMapper studentMapper,
            PasswordEncoder passwordEncoder,
            ApplicationEventPublisher eventPublisher,
            ObjectProvider<PiiCryptoService> piiCryptoServiceProvider,
            ObjectProvider<SysRefreshTokenMapper> refreshTokenMapperProvider) {
        this(userMapper, coachMapper, studentMapper, passwordEncoder, eventPublisher,
                piiCryptoServiceProvider != null ? piiCryptoServiceProvider.getIfAvailable() : null,
                refreshTokenMapperProvider != null ? refreshTokenMapperProvider.getIfAvailable() : null);
    }

    public UserCommandService(
            SysUserMapper userMapper,
            SysCoachMapper coachMapper,
            SysStudentMapper studentMapper,
            PasswordEncoder passwordEncoder,
            ApplicationEventPublisher eventPublisher,
            PiiCryptoService piiCryptoService,
            SysRefreshTokenMapper refreshTokenMapper) {
        this.userMapper = userMapper;
        this.coachMapper = coachMapper;
        this.studentMapper = studentMapper;
        this.passwordEncoder = passwordEncoder;
        this.eventPublisher = eventPublisher;
        this.piiCryptoService = piiCryptoService;
        this.refreshTokenMapper = refreshTokenMapper;
    }

    public UserCommandService(
            SysUserMapper userMapper,
            SysCoachMapper coachMapper,
            SysStudentMapper studentMapper,
            PasswordEncoder passwordEncoder,
            ApplicationEventPublisher eventPublisher) {
        this(userMapper, coachMapper, studentMapper, passwordEncoder, eventPublisher,
                (PiiCryptoService) null, (SysRefreshTokenMapper) null);
    }

    public UserCommandService(
            SysUserMapper userMapper,
            SysCoachMapper coachMapper,
            SysStudentMapper studentMapper,
            PasswordEncoder passwordEncoder) {
        this(userMapper, coachMapper, studentMapper, passwordEncoder, null,
                (PiiCryptoService) null, (SysRefreshTokenMapper) null);
    }

    @Transactional(rollbackFor = Exception.class)
    @CacheEvict(cacheNames = RedisCacheConfig.SCHOOLS_PUBLIC_DETAIL, allEntries = true)
    public void createCoach(SecurityUser su, UserController.CreateCoachBody body) {
        Long schoolId = resolveSchoolId(su, body.getSchoolId());
        assertSchoolScope(su, schoolId);
        checkUsername(body.getUsername());

        SysUser u = new SysUser();
        u.setUsername(body.getUsername());
        u.setPassword(passwordEncoder.encode(body.getPassword()));
        u.setPhone(body.getPhone());
        u.setNickname(body.getNickname());
        u.setRoleCode(Roles.COACH);
        u.setSchoolId(schoolId);
        u.setStatus(1);
        userMapper.insert(u);

        SysCoach c = new SysCoach();
        c.setUserId(u.getId());
        c.setSchoolId(schoolId);
        c.setLicenseNo(body.getLicenseNo());
        c.setSpecialty(body.getSpecialty());
        c.setIntro(body.getIntro());
        coachMapper.insert(c);
        if (eventPublisher != null) {
            eventPublisher.publishEvent(ChatRelationshipEvent.coachCreated(schoolId, c.getId(), u.getId()));
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void createStudent(SecurityUser su, UserController.CreateStudentBody body) {
        Long schoolId = resolveSchoolId(su, body.getSchoolId());
        assertSchoolScope(su, schoolId);
        checkUsername(body.getUsername());

        SysUser u = new SysUser();
        u.setUsername(body.getUsername());
        u.setPassword(passwordEncoder.encode(body.getPassword()));
        u.setPhone(body.getPhone());
        u.setNickname(body.getNickname());
        u.setRoleCode(Roles.STUDENT);
        u.setSchoolId(schoolId);
        u.setStatus(1);
        userMapper.insert(u);

        if (body.getCoachId() != null) {
            SysCoach coach = coachMapper.selectById(body.getCoachId());
            if (coach == null) {
                throw new BusinessException("教练不存在");
            }
            if (!Objects.equals(coach.getSchoolId(), schoolId)) {
                throw new BusinessException("所选教练不属于指定驾校");
            }
        }

        SysStudent st = new SysStudent();
        st.setUserId(u.getId());
        st.setSchoolId(schoolId);
        st.setCoachId(body.getCoachId());
        if (body.getIdCardNo() != null && !body.getIdCardNo().isBlank()) {
            PiiCryptoService crypto = piiCryptoService != null ? piiCryptoService : PiiCryptoService.noKeyFallback();
            PiiCryptoService.ProtectedIdCard protectedId =
                    crypto.protectIdCard(body.getIdCardNo(), PiiCryptoService.AAD_STUDENT);
            st.setIdCardNo(protectedId.masked());
            st.setIdCardMasked(protectedId.masked());
            st.setIdCardCipher(protectedId.cipher());
            st.setIdCardHash(protectedId.hash());
        }
        studentMapper.insert(st);
        if (eventPublisher != null && body.getCoachId() != null) {
            eventPublisher.publishEvent(new StudentCoachAssignedEvent(
                    schoolId, body.getCoachId(), st.getId()));
        }
    }

    @AuditLog(
            module = "USER",
            action = "USER_STATUS_CHANGE",
            resourceType = "USER",
            resourceIdSpel = "#id",
            summarySpel = "'变更用户状态 status=' + #status")
    @Transactional(rollbackFor = Exception.class)
    public void updateStatus(Long id, int status) {
        if (status != 0 && status != 1) {
            throw new BusinessException("非法状态");
        }
        SysUser existing = userMapper.selectById(id);
        int nextVersion = (existing == null || existing.getTokenVersion() == null ? 0 : existing.getTokenVersion()) + 1;
        SysUser u = new SysUser();
        u.setId(id);
        u.setStatus(status);
        u.setTokenVersion(nextVersion);
        userMapper.updateById(u);
        if (status == 0 && refreshTokenMapper != null) {
            refreshTokenMapper.revokeAllByUserId(id);
        }
        if (eventPublisher != null) {
            eventPublisher.publishEvent(ChatRelationshipEvent.userStatusChanged(id, status));
        }
    }

    private void checkUsername(String username) {
        Long c = userMapper.selectCount(new LambdaQueryWrapper<SysUser>().eq(SysUser::getUsername, username));
        if (c != null && c > 0) {
            throw new BusinessException("用户名已存在");
        }
    }

    private Long resolveSchoolId(SecurityUser su, Long bodySchoolId) {
        if (Roles.ADMIN.equals(su.getRoleCode())) {
            if (bodySchoolId == null) {
                throw new BusinessException("请指定驾校");
            }
            return bodySchoolId;
        }
        if (su.getSchoolId() == null) {
            throw new BusinessException("驾校身份未绑定组织范围");
        }
        return su.getSchoolId();
    }

    private void assertSchoolScope(SecurityUser su, Long schoolId) {
        if (Roles.SCHOOL.equals(su.getRoleCode()) && (su.getSchoolId() == null || !su.getSchoolId().equals(schoolId))) {
            throw new BusinessException("只能为本驾校创建账号");
        }
    }
}
