package com.jiakao.ydt.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.RedisCacheConfig;
import com.jiakao.ydt.dto.ChangePasswordRequest;
import com.jiakao.ydt.dto.LoginResponse;
import com.jiakao.ydt.dto.UserProfileVO;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysRefreshTokenMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.audit.AuditLog;
import com.jiakao.ydt.security.crypto.PiiCryptoService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Iterator;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 当前登录用户自助个人资料编辑与修改密码写路径服务（Package 2: AC-PF-01 / AC-PF-02）。
 */
@Service
public class UserProfileCommandService {

    private static final Pattern CN_MOBILE = Pattern.compile("^1[3-9]\\d{9}$");
    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$");
    private static final Pattern ID_CARD_18 = Pattern.compile("^\\d{17}[\\dXx]$");
    private static final BigDecimal MAX_PRICE = new BigDecimal("999999");

    private static final Set<String> COMMON_FIELDS = Set.of("nickname", "phone", "email", "avatar");
    private static final Set<String> STUDENT_ALLOWED = Set.of("nickname", "phone", "email", "avatar", "idCardNo");
    private static final Set<String> COACH_ALLOWED = Set.of(
            "nickname", "phone", "email", "avatar", "licenseNo", "specialty", "intro");
    private static final Set<String> SCHOOL_ALLOWED = Set.of(
            "nickname", "phone", "email", "avatar",
            "shortName", "city", "address", "contactName", "contactPhone",
            "contactEmail", "workHours", "priceC1", "priceC2");
    private static final Set<String> ADMIN_ALLOWED = COMMON_FIELDS;

    private final SysUserMapper userMapper;
    private final SysStudentMapper studentMapper;
    private final SysCoachMapper coachMapper;
    private final SysSchoolMapper schoolMapper;
    private final PasswordEncoder passwordEncoder;
    private final AuthService authService;
    private final CacheManager cacheManager;
    private final PiiCryptoService piiCryptoService;
    private final SysRefreshTokenMapper refreshTokenMapper;

    @Autowired
    public UserProfileCommandService(
            SysUserMapper userMapper,
            SysStudentMapper studentMapper,
            SysCoachMapper coachMapper,
            SysSchoolMapper schoolMapper,
            PasswordEncoder passwordEncoder,
            AuthService authService,
            ObjectProvider<CacheManager> cacheManagerProvider,
            ObjectProvider<PiiCryptoService> piiCryptoServiceProvider,
            ObjectProvider<SysRefreshTokenMapper> refreshTokenMapperProvider) {
        this(userMapper, studentMapper, coachMapper, schoolMapper, passwordEncoder, authService,
                cacheManagerProvider == null ? null : cacheManagerProvider.getIfAvailable(),
                piiCryptoServiceProvider == null ? null : piiCryptoServiceProvider.getIfAvailable(),
                refreshTokenMapperProvider == null ? null : refreshTokenMapperProvider.getIfAvailable());
    }

    public UserProfileCommandService(
            SysUserMapper userMapper,
            SysStudentMapper studentMapper,
            SysCoachMapper coachMapper,
            SysSchoolMapper schoolMapper,
            PasswordEncoder passwordEncoder,
            AuthService authService,
            CacheManager cacheManager) {
        this(userMapper, studentMapper, coachMapper, schoolMapper, passwordEncoder, authService,
                cacheManager, null, null);
    }

    public UserProfileCommandService(
            SysUserMapper userMapper,
            SysStudentMapper studentMapper,
            SysCoachMapper coachMapper,
            SysSchoolMapper schoolMapper,
            PasswordEncoder passwordEncoder,
            AuthService authService,
            CacheManager cacheManager,
            PiiCryptoService piiCryptoService,
            SysRefreshTokenMapper refreshTokenMapper) {
        this.userMapper = userMapper;
        this.studentMapper = studentMapper;
        this.coachMapper = coachMapper;
        this.schoolMapper = schoolMapper;
        this.passwordEncoder = passwordEncoder;
        this.authService = authService;
        this.cacheManager = cacheManager;
        this.piiCryptoService = piiCryptoService;
        this.refreshTokenMapper = refreshTokenMapper;
    }

    @Transactional(rollbackFor = Exception.class)
    public UserProfileVO updateMyProfile(SecurityUser securityUser, JsonNode body) {
        if (securityUser == null || securityUser.getId() == null) {
            throw new BusinessException(401, "请先登录");
        }
        if (body == null || !body.isObject()) {
            throw new BusinessException(400, "请求体必须是 JSON 对象");
        }
        SysUser user = userMapper.selectById(securityUser.getId());
        if (user == null || (user.getStatus() != null && user.getStatus() == 0)) {
            throw new BusinessException(401, "用户不存在或已禁用");
        }
        String roleCode = user.getRoleCode() == null ? "" : user.getRoleCode().trim().toUpperCase(Locale.ROOT);
        Set<String> allowedFields = allowedFieldsForRole(roleCode);

        Iterator<String> names = body.fieldNames();
        while (names.hasNext()) {
            String field = names.next();
            if (!allowedFields.contains(field)) {
                throw new BusinessException(400, "不允许修改系统字段或非当前角色字段: " + field);
            }
        }

        String nickname = requireText(body, "nickname", "昵称/姓名", 1, 32);
        user.setNickname(nickname);

        if (body.has("phone")) {
            String phone = optionalText(body, "phone", "手机号", 32);
            if (phone != null && !CN_MOBILE.matcher(phone).matches()) {
                throw new BusinessException(400, "手机号格式不正确");
            }
            user.setPhone(phone);
        }
        if (body.has("email")) {
            String email = optionalText(body, "email", "邮箱", 64);
            if (email != null && !EMAIL_PATTERN.matcher(email).matches()) {
                throw new BusinessException(400, "邮箱格式不正确");
            }
            user.setEmail(email);
        }
        if (body.has("avatar")) {
            String avatar = optionalText(body, "avatar", "头像地址", 255);
            if (avatar != null && !isSafeAvatarUrl(avatar)) {
                throw new BusinessException(400, "头像地址仅支持 http(s):// 或站内相对路径");
            }
            user.setAvatar(avatar);
        }
        userMapper.updateById(user);

        if (Roles.STUDENT.equals(roleCode)) {
            updateStudentProfile(user, body);
        } else if (Roles.COACH.equals(roleCode)) {
            updateCoachProfile(user, body);
            evictPublicSchoolCaches();
        } else if (Roles.SCHOOL.equals(roleCode)) {
            updateSchoolProfile(user, body);
            evictPublicSchoolCaches();
        }

        return authService.profile(user.getId());
    }

    @AuditLog(
            module = "AUTH",
            action = "PASSWORD_CHANGE",
            resourceType = "USER",
            resourceIdSpel = "#securityUser?.id",
            summary = "用户自助修改密码")
    @Transactional(rollbackFor = Exception.class)
    public LoginResponse changeMyPassword(SecurityUser securityUser, ChangePasswordRequest req) {
        if (securityUser == null || securityUser.getId() == null) {
            throw new BusinessException(401, "请先登录");
        }
        if (req == null || req.getCurrentPassword() == null || req.getCurrentPassword().isBlank()) {
            throw new BusinessException(400, "请输入当前密码");
        }
        if (req.getNewPassword() == null || req.getNewPassword().length() < 6 || req.getNewPassword().length() > 64) {
            throw new BusinessException(400, "新密码长度需在 6 到 64 位之间");
        }
        SysUser user = userMapper.selectById(securityUser.getId());
        if (user == null || (user.getStatus() != null && user.getStatus() == 0)) {
            throw new BusinessException(401, "用户不存在或已禁用");
        }
        if (!passwordEncoder.matches(req.getCurrentPassword(), user.getPassword())) {
            throw new BusinessException(400, "当前密码不正确");
        }
        if (passwordEncoder.matches(req.getNewPassword(), user.getPassword())) {
            throw new BusinessException(400, "新密码不能与当前密码相同");
        }
        user.setPassword(passwordEncoder.encode(req.getNewPassword()));
        int nextVersion = (user.getTokenVersion() == null ? 0 : user.getTokenVersion()) + 1;
        user.setTokenVersion(nextVersion);
        userMapper.updateById(user);
        if (refreshTokenMapper != null) {
            refreshTokenMapper.revokeAllByUserId(user.getId());
        }
        return authService.refreshLogin(user.getId());
    }

    private void updateStudentProfile(SysUser user, JsonNode body) {
        if (!body.has("idCardNo")) {
            return;
        }
        String rawIdCard = optionalText(body, "idCardNo", "身份证号", 32);
        if (rawIdCard == null) {
            // Blank or null leaves existing ID card intact per spec
            return;
        }
        if (!ID_CARD_18.matcher(rawIdCard).matches()) {
            throw new BusinessException(400, "身份证号格式不正确，请输入 18 位有效证件号");
        }
        SysStudent st = studentMapper.selectOne(new LambdaQueryWrapper<SysStudent>()
                .eq(SysStudent::getUserId, user.getId()));
        if (st == null) {
            throw new BusinessException(400, "学员档案不存在");
        }
        PiiCryptoService crypto = piiCryptoService != null ? piiCryptoService : PiiCryptoService.noKeyFallback();
        PiiCryptoService.ProtectedIdCard protectedId =
                crypto.protectIdCard(rawIdCard.toUpperCase(Locale.ROOT), PiiCryptoService.AAD_STUDENT);
        st.setIdCardNo(protectedId.masked());
        st.setIdCardMasked(protectedId.masked());
        st.setIdCardCipher(protectedId.cipher());
        st.setIdCardHash(protectedId.hash());
        studentMapper.updateById(st);
    }

    private void updateCoachProfile(SysUser user, JsonNode body) {
        boolean hasCoachField = body.has("licenseNo") || body.has("specialty") || body.has("intro");
        if (!hasCoachField) {
            return;
        }
        SysCoach coach = coachMapper.selectOne(new LambdaQueryWrapper<SysCoach>()
                .eq(SysCoach::getUserId, user.getId()));
        if (coach == null) {
            throw new BusinessException(400, "教练档案不存在");
        }
        if (body.has("licenseNo")) {
            coach.setLicenseNo(optionalText(body, "licenseNo", "教练证号", 64));
        }
        if (body.has("specialty")) {
            coach.setSpecialty(optionalText(body, "specialty", "擅长科目/车型", 64));
        }
        if (body.has("intro")) {
            coach.setIntro(optionalText(body, "intro", "个人带教简介", 512));
        }
        coachMapper.updateById(coach);
    }

    private void updateSchoolProfile(SysUser user, JsonNode body) {
        boolean hasSchoolField = body.has("shortName") || body.has("city") || body.has("address")
                || body.has("contactName") || body.has("contactPhone") || body.has("contactEmail")
                || body.has("workHours") || body.has("priceC1") || body.has("priceC2");
        if (!hasSchoolField) {
            return;
        }
        SysSchool school = schoolMapper.selectOne(new LambdaQueryWrapper<SysSchool>()
                .eq(SysSchool::getUserId, user.getId()));
        if (school == null && user.getSchoolId() != null) {
            school = schoolMapper.selectById(user.getSchoolId());
        }
        if (school == null) {
            throw new BusinessException(400, "驾校档案不存在");
        }
        if (body.has("shortName")) {
            school.setShortName(requireText(body, "shortName", "驾校简称", 1, 64));
        }
        if (body.has("city")) {
            school.setCity(optionalText(body, "city", "所在城市", 64));
        }
        if (body.has("address")) {
            school.setAddress(optionalText(body, "address", "驾校地址", 255));
        }
        if (body.has("contactName")) {
            school.setContactName(optionalText(body, "contactName", "联系人", 64));
        }
        if (body.has("contactPhone")) {
            school.setContactPhone(optionalText(body, "contactPhone", "联系电话", 32));
        }
        if (body.has("contactEmail")) {
            String contactEmail = optionalText(body, "contactEmail", "联系邮箱", 128);
            if (contactEmail != null && !EMAIL_PATTERN.matcher(contactEmail).matches()) {
                throw new BusinessException(400, "联系邮箱格式不正确");
            }
            school.setContactEmail(contactEmail);
        }
        if (body.has("workHours")) {
            school.setWorkHours(optionalText(body, "workHours", "营业时间", 255));
        }
        if (body.has("priceC1")) {
            school.setPriceC1(optionalPrice(body, "priceC1", "C1 班型参考价"));
        }
        if (body.has("priceC2")) {
            school.setPriceC2(optionalPrice(body, "priceC2", "C2 班型参考价"));
        }
        schoolMapper.updateById(school);
    }

    private void evictPublicSchoolCaches() {
        if (cacheManager == null) {
            return;
        }
        for (String name : new String[]{
                RedisCacheConfig.SCHOOLS_PUBLIC_LIST,
                RedisCacheConfig.SCHOOLS_PUBLIC_RANKINGS,
                RedisCacheConfig.SCHOOLS_PUBLIC_DETAIL
        }) {
            Cache cache = cacheManager.getCache(name);
            if (cache != null) {
                cache.clear();
            }
        }
    }

    private static Set<String> allowedFieldsForRole(String roleCode) {
        return switch (roleCode) {
            case Roles.STUDENT -> STUDENT_ALLOWED;
            case Roles.COACH -> COACH_ALLOWED;
            case Roles.SCHOOL -> SCHOOL_ALLOWED;
            case Roles.ADMIN -> ADMIN_ALLOWED;
            default -> COMMON_FIELDS;
        };
    }

    private static String requireText(JsonNode body, String field, String label, int minLen, int maxLen) {
        JsonNode node = body.get(field);
        if (node == null || node.isNull()) {
            throw new BusinessException(400, label + "不能为空");
        }
        if (!node.isTextual()) {
            throw new BusinessException(400, label + "必须为文本");
        }
        String trimmed = node.asText().trim();
        int cp = trimmed.codePointCount(0, trimmed.length());
        if (cp < minLen || cp > maxLen) {
            throw new BusinessException(400, label + "长度需在 " + minLen + " 到 " + maxLen + " 字之间");
        }
        return trimmed;
    }

    private static String optionalText(JsonNode body, String field, String label, int maxLen) {
        JsonNode node = body.get(field);
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isTextual()) {
            throw new BusinessException(400, label + "必须为文本");
        }
        String trimmed = node.asText().trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.codePointCount(0, trimmed.length()) > maxLen) {
            throw new BusinessException(400, label + "不能超过 " + maxLen + " 字");
        }
        return trimmed;
    }

    private static BigDecimal optionalPrice(JsonNode body, String field, String label) {
        JsonNode node = body.get(field);
        if (node == null || node.isNull()) {
            return null;
        }
        BigDecimal value;
        if (node.isNumber()) {
            value = node.decimalValue();
        } else if (node.isTextual()) {
            String text = node.asText().trim();
            if (text.isEmpty()) {
                return null;
            }
            try {
                value = new BigDecimal(text);
            } catch (NumberFormatException ex) {
                throw new BusinessException(400, label + "格式不正确");
            }
        } else {
            throw new BusinessException(400, label + "格式不正确");
        }
        if (value.compareTo(BigDecimal.ZERO) < 0 || value.compareTo(MAX_PRICE) > 0) {
            throw new BusinessException(400, label + "需在 0 到 999999 之间");
        }
        return value;
    }

    private static boolean isSafeAvatarUrl(String url) {
        if (url.chars().anyMatch(c -> Character.isWhitespace(c) || Character.isISOControl(c))) {
            return false;
        }
        String lower = url.toLowerCase(Locale.ROOT);
        if (lower.startsWith("http://") || lower.startsWith("https://")) {
            return true;
        }
        return url.startsWith("/") && !url.startsWith("//");
    }
}
