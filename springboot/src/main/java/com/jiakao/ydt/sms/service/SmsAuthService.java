package com.jiakao.ydt.sms.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.dto.LoginResponse;
import com.jiakao.ydt.dto.UserProfileVO;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.JwtUtils;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.audit.AuditLog;
import com.jiakao.ydt.security.audit.AuditLogService;
import com.jiakao.ydt.security.auth.RefreshTokenService;
import com.jiakao.ydt.security.ratelimit.PublicRateLimitGuard;
import com.jiakao.ydt.security.verify.DevLogVerificationChannel;
import com.jiakao.ydt.service.AuthService;
import com.jiakao.ydt.service.OnboardingAuditService;
import com.jiakao.ydt.sms.dto.PhoneBindRequest;
import com.jiakao.ydt.sms.dto.SmsLoginRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.lang.Nullable;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.util.List;
import java.util.Objects;

/**
 * 手机短信登录与个人手机号安全绑定/换绑业务编排（FEAT-01）。
 * <p>严格执行：重复手机号 fail-closed、账号状态/审核/注销状态校验、换绑二次身份复核与全库手机号唯一性校验。</p>
 */
@Slf4j
@Service
public class SmsAuthService {

    private static final String USERNAME_CHARS = "abcdefghjkmnpqrstuvwxyz23456789";

    private final SmsOtpService smsOtpService;
    private final SysUserMapper userMapper;
    private final SysStudentMapper studentMapper;
    private final SysSchoolMapper schoolMapper;
    private final SysCoachMapper coachMapper;
    private final PasswordEncoder passwordEncoder;
    @Nullable
    private final AuthService authService;
    @Nullable
    private final JwtUtils jwtUtils;
    @Nullable
    private final RefreshTokenService refreshTokenService;
    @Nullable
    private final PublicRateLimitGuard publicRateLimitGuard;
    private final SecureRandom secureRandom = new SecureRandom();

    @Autowired
    public SmsAuthService(
            SmsOtpService smsOtpService,
            SysUserMapper userMapper,
            SysStudentMapper studentMapper,
            SysSchoolMapper schoolMapper,
            SysCoachMapper coachMapper,
            PasswordEncoder passwordEncoder,
            ObjectProvider<AuthService> authServiceProvider,
            ObjectProvider<JwtUtils> jwtUtilsProvider,
            ObjectProvider<RefreshTokenService> refreshTokenServiceProvider,
            ObjectProvider<PublicRateLimitGuard> publicRateLimitGuardProvider) {
        this(
                smsOtpService,
                userMapper,
                studentMapper,
                schoolMapper,
                coachMapper,
                passwordEncoder,
                authServiceProvider == null ? null : authServiceProvider.getIfAvailable(),
                jwtUtilsProvider == null ? null : jwtUtilsProvider.getIfAvailable(),
                refreshTokenServiceProvider == null ? null : refreshTokenServiceProvider.getIfAvailable(),
                publicRateLimitGuardProvider == null ? null : publicRateLimitGuardProvider.getIfAvailable());
    }

    public SmsAuthService(
            SmsOtpService smsOtpService,
            SysUserMapper userMapper,
            SysStudentMapper studentMapper,
            SysSchoolMapper schoolMapper,
            SysCoachMapper coachMapper,
            PasswordEncoder passwordEncoder,
            @Nullable AuthService authService,
            @Nullable JwtUtils jwtUtils,
            @Nullable RefreshTokenService refreshTokenService,
            @Nullable PublicRateLimitGuard publicRateLimitGuard) {
        this.smsOtpService = Objects.requireNonNull(smsOtpService, "smsOtpService");
        this.userMapper = Objects.requireNonNull(userMapper, "userMapper");
        this.studentMapper = Objects.requireNonNull(studentMapper, "studentMapper");
        this.schoolMapper = Objects.requireNonNull(schoolMapper, "schoolMapper");
        this.coachMapper = Objects.requireNonNull(coachMapper, "coachMapper");
        this.passwordEncoder = Objects.requireNonNull(passwordEncoder, "passwordEncoder");
        this.authService = authService;
        this.jwtUtils = jwtUtils;
        this.refreshTokenService = refreshTokenService;
        this.publicRateLimitGuard = publicRateLimitGuard;
    }

    @AuditLog(
            module = "SMS",
            action = "SMS_LOGIN",
            resourceType = "USER",
            summarySpel = "'手机短信验证码登录: ' + T(com.jiakao.ydt.security.verify.DevLogVerificationChannel).maskPhone(#req?.phone)")
    @Transactional(rollbackFor = Exception.class)
    public LoginResponse loginBySms(SmsLoginRequest req, String clientIp) {
        if (req == null) {
            throw new BusinessException(400, "请求参数不能为空");
        }
        if (publicRateLimitGuard != null) {
            publicRateLimitGuard.checkLoginByIp(clientIp);
        }

        String phone = SmsOtpService.normalizePhone(req.getPhone());
        smsOtpService.verifyAndConsumeOtp("LOGIN", phone, req.getCode());

        List<SysUser> matchedUsers = userMapper.selectList(
                new LambdaQueryWrapper<SysUser>().eq(SysUser::getPhone, phone));
        if (matchedUsers != null && matchedUsers.size() > 1) {
            log.warn("sms_login_duplicate_phone_blocked phone={} count={}",
                    DevLogVerificationChannel.maskPhone(phone), matchedUsers.size());
            throw new BusinessException(409, "该手机号关联多个账号，存在安全冲突，请联系平台管理员处理");
        }

        SysUser user = (matchedUsers == null || matchedUsers.isEmpty()) ? null : matchedUsers.get(0);
        if (user == null) {
            if (!Boolean.TRUE.equals(req.getAutoRegisterStudent())) {
                throw new BusinessException(404, "该手机号尚未绑定任何账号，请先注册或勾选自动注册学员账号");
            }
            user = autoRegisterStudent(phone);
        } else {
            validateAccountLoginEligible(user);
        }

        if (authService != null) {
            return authService.refreshLogin(user.getId());
        }
        if (jwtUtils == null) {
            throw new BusinessException(500, "认证服务暂不可用");
        }
        String token = jwtUtils.createToken(user.getId(), user.getRoleCode(), user.getSchoolId(), user.getTokenVersion());
        String refreshToken = refreshTokenService == null
                ? null
                : refreshTokenService.issueFamily(user.getId(),
                        clientIp != null ? clientIp : AuditLogService.resolveCurrentClientIp());
        return new LoginResponse(token, toMinimalProfile(user), refreshToken);
    }

    @AuditLog(
            module = "SMS",
            action = "PHONE_BIND",
            resourceType = "USER",
            resourceIdSpel = "#securityUser?.id",
            summarySpel = "'绑定/更换手机号: ' + T(com.jiakao.ydt.security.verify.DevLogVerificationChannel).maskPhone(#req?.newPhone)")
    @Transactional(rollbackFor = Exception.class)
    public UserProfileVO bindPhone(SecurityUser securityUser, PhoneBindRequest req) {
        if (securityUser == null || securityUser.getId() == null) {
            throw new BusinessException(401, "请先登录");
        }
        if (req == null) {
            throw new BusinessException(400, "请求参数不能为空");
        }
        SysUser user = userMapper.selectById(securityUser.getId());
        if (user == null || (user.getStatus() != null && user.getStatus() == 0)) {
            throw new BusinessException(401, "用户不存在或已禁用");
        }

        String newPhone = SmsOtpService.normalizePhone(req.getNewPhone());
        String existingPhone = trimToNull(user.getPhone());

        // 身份复核：已绑定旧手机者须校验原手机 OTP 或当前密码；未绑定者须校验当前密码
        if (existingPhone != null) {
            if (hasText(req.getOldPhoneCode())) {
                smsOtpService.verifyAndConsumeOtp("BIND_PHONE", existingPhone, req.getOldPhoneCode());
            } else if (hasText(req.getCurrentPassword())) {
                if (!passwordEncoder.matches(req.getCurrentPassword(), user.getPassword())) {
                    throw new BusinessException(400, "当前登录密码不正确，无法更换手机号");
                }
            } else {
                throw new BusinessException(400, "换绑手机号需先验证当前登录密码或原手机短信验证码");
            }
        } else {
            if (!hasText(req.getCurrentPassword())
                    || !passwordEncoder.matches(req.getCurrentPassword(), user.getPassword())) {
                throw new BusinessException(400, "首次绑定手机号需输入正确的当前登录密码进行身份复核");
            }
        }

        smsOtpService.verifyAndConsumeOtp("BIND_PHONE", newPhone, req.getNewPhoneCode());

        Long duplicateCount = userMapper.selectCount(new LambdaQueryWrapper<SysUser>()
                .eq(SysUser::getPhone, newPhone)
                .ne(SysUser::getId, user.getId()));
        if (duplicateCount != null && duplicateCount > 0) {
            throw new BusinessException(400, "该手机号已被其他账号绑定，请更换手机号");
        }

        user.setPhone(newPhone);
        userMapper.updateById(user);
        return authService != null ? authService.profile(user.getId()) : toMinimalProfile(user);
    }

    private SysUser autoRegisterStudent(String phone) {
        String username = generateUniqueStudentUsername(phone);
        String randomPassword = randomAlphaNum(16);

        SysUser u = new SysUser();
        u.setUsername(username);
        u.setPassword(passwordEncoder.encode(randomPassword));
        u.setNickname("学员" + phone.substring(phone.length() - 4));
        u.setPhone(phone);
        u.setRoleCode(Roles.STUDENT);
        u.setStatus(1);
        u.setTokenVersion(0);
        userMapper.insert(u);

        SysStudent st = new SysStudent();
        st.setUserId(u.getId());
        st.setSchoolId(null);
        st.setLearningStage(1);
        studentMapper.insert(st);
        return u;
    }

    private String generateUniqueStudentUsername(String phone) {
        String suffix = phone.substring(phone.length() - 4);
        for (int i = 0; i < 6; i++) {
            String candidate = "stu_" + suffix + "_" + randomAlphaNum(5);
            Long exists = userMapper.selectCount(new LambdaQueryWrapper<SysUser>()
                    .eq(SysUser::getUsername, candidate));
            if (exists == null || exists == 0) {
                return candidate;
            }
        }
        return "stu_" + suffix + "_" + System.currentTimeMillis();
    }

    private String randomAlphaNum(int length) {
        StringBuilder sb = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            sb.append(USERNAME_CHARS.charAt(secureRandom.nextInt(USERNAME_CHARS.length())));
        }
        return sb.toString();
    }

    private void validateAccountLoginEligible(SysUser u) {
        if (u.getUsername() != null && u.getUsername().startsWith("deleted_user_")) {
            throw new BusinessException(403, "该账号已完成注销，无法继续登录");
        }
        if (u.getStatus() == null || u.getStatus() == 0) {
            if (Roles.SCHOOL.equals(u.getRoleCode())) {
                SysSchool school = schoolMapper.selectOne(new LambdaQueryWrapper<SysSchool>()
                        .eq(SysSchool::getUserId, u.getId()));
                if (school == null && u.getSchoolId() != null) {
                    school = schoolMapper.selectById(u.getSchoolId());
                }
                if (school != null) {
                    String st = OnboardingAuditService.normalizeAuditStatus(school.getAuditStatus());
                    if (OnboardingAuditService.STATUS_PENDING_REVIEW.equals(st)) {
                        throw new BusinessException(403, "您的驾校入驻申请正在审核中，审核通过后即可登录");
                    }
                    if (OnboardingAuditService.STATUS_REJECTED.equals(st)) {
                        String remark = trimToNull(school.getAuditRemark());
                        throw new BusinessException(403, "您的驾校入驻申请未通过审核" + (remark != null ? "：" + remark : ""));
                    }
                }
            } else if (Roles.COACH.equals(u.getRoleCode())) {
                SysCoach coach = coachMapper.selectOne(new LambdaQueryWrapper<SysCoach>()
                        .eq(SysCoach::getUserId, u.getId()));
                if (coach != null) {
                    String st = OnboardingAuditService.normalizeAuditStatus(coach.getAuditStatus());
                    if (OnboardingAuditService.STATUS_PENDING_REVIEW.equals(st)) {
                        throw new BusinessException(403, "您的教练入驻申请正在审核中，审核通过后即可登录");
                    }
                    if (OnboardingAuditService.STATUS_REJECTED.equals(st)) {
                        String remark = trimToNull(coach.getAuditRemark());
                        throw new BusinessException(403, "您的教练入驻申请未通过审核" + (remark != null ? "：" + remark : ""));
                    }
                }
            }
            throw new BusinessException(403, "账号已被禁用或处于注销冷静期，请联系管理员");
        }
    }

    private static UserProfileVO toMinimalProfile(SysUser u) {
        UserProfileVO vo = new UserProfileVO();
        vo.setId(u.getId());
        vo.setUsername(u.getUsername());
        vo.setNickname(u.getNickname());
        vo.setPhone(u.getPhone());
        vo.setEmail(u.getEmail());
        vo.setAvatar(u.getAvatar());
        vo.setRoleCode(u.getRoleCode());
        vo.setSchoolId(u.getSchoolId());
        vo.setCreateTime(u.getCreateTime());
        return vo;
    }

    private static boolean hasText(@Nullable String s) {
        return s != null && !s.isBlank();
    }

    @Nullable
    private static String trimToNull(@Nullable String s) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }
}
