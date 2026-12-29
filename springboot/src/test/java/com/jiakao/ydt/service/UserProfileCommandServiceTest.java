package com.jiakao.ydt.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.common.exception.GlobalExceptionHandler;
import com.jiakao.ydt.config.RedisCacheConfig;
import com.jiakao.ydt.controller.AuthController;
import com.jiakao.ydt.dto.ChangePasswordRequest;
import com.jiakao.ydt.dto.LoginResponse;
import com.jiakao.ydt.dto.UserProfileVO;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.BizReviewMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysRefreshTokenMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.JwtAuthFilter;
import com.jiakao.ydt.security.JwtUtils;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.crypto.PiiCryptoService;
import jakarta.servlet.FilterChain;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Package 2 (AC-PF-01 / AC-PF-02): 四角色个人资料查看/编辑、防批量赋值校验与修改密码吊销旧 Token 测试。
 */
class UserProfileCommandServiceTest {

    private static final String TEST_JWT_SECRET = "0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final String TEST_PII_MASTER_KEY = Base64.getEncoder()
            .encodeToString("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8));

    private SysUserMapper userMapper;
    private SysStudentMapper studentMapper;
    private SysCoachMapper coachMapper;
    private SysSchoolMapper schoolMapper;
    private BizReviewMapper reviewMapper;
    private SysRefreshTokenMapper refreshTokenMapper;
    private PiiCryptoService piiCryptoService;
    private PasswordEncoder passwordEncoder;
    private JwtUtils jwtUtils;
    private AuthService authService;
    private CacheManager cacheManager;
    private Cache listCache;
    private Cache rankingsCache;
    private Cache detailCache;
    private UserProfileCommandService profileService;
    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    @BeforeAll
    static void initMybatisTables() {
        var assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "user-profile-test");
        assistant.setCurrentNamespace(UserProfileCommandServiceTest.class.getName());
        TableInfoHelper.initTableInfo(assistant, SysUser.class);
        TableInfoHelper.initTableInfo(assistant, SysStudent.class);
        TableInfoHelper.initTableInfo(assistant, SysCoach.class);
        TableInfoHelper.initTableInfo(assistant, SysSchool.class);
    }

    @BeforeEach
    void setUp() {
        userMapper = mock(SysUserMapper.class);
        studentMapper = mock(SysStudentMapper.class);
        coachMapper = mock(SysCoachMapper.class);
        schoolMapper = mock(SysSchoolMapper.class);
        reviewMapper = mock(BizReviewMapper.class);
        refreshTokenMapper = mock(SysRefreshTokenMapper.class);
        piiCryptoService = new PiiCryptoService(TEST_PII_MASTER_KEY, false);
        passwordEncoder = new BCryptPasswordEncoder();
        jwtUtils = new JwtUtils(TEST_JWT_SECRET, 120);
        authService = new AuthService(userMapper, schoolMapper, studentMapper, coachMapper,
                reviewMapper, passwordEncoder, jwtUtils);

        cacheManager = mock(CacheManager.class);
        listCache = mock(Cache.class);
        rankingsCache = mock(Cache.class);
        detailCache = mock(Cache.class);
        when(cacheManager.getCache(RedisCacheConfig.SCHOOLS_PUBLIC_LIST)).thenReturn(listCache);
        when(cacheManager.getCache(RedisCacheConfig.SCHOOLS_PUBLIC_RANKINGS)).thenReturn(rankingsCache);
        when(cacheManager.getCache(RedisCacheConfig.SCHOOLS_PUBLIC_DETAIL)).thenReturn(detailCache);

        // Verify backwards-compatible 7-arg constructor still exists
        assertThat(new UserProfileCommandService(
                userMapper, studentMapper, coachMapper, schoolMapper, passwordEncoder, authService, cacheManager))
                .isNotNull();

        profileService = new UserProfileCommandService(
                userMapper, studentMapper, coachMapper, schoolMapper, passwordEncoder, authService,
                cacheManager, piiCryptoService, refreshTokenMapper);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void studentProfileReturnsMaskedIdCardAndAllowsSelfWhitelistUpdateWithoutEvictingSchoolCache() throws Exception {
        SysUser user = buildUser(101L, "stu01", Roles.STUDENT, 10L);
        SysStudent st = new SysStudent();
        st.setId(201L);
        st.setUserId(101L);
        st.setSchoolId(10L);
        st.setCoachId(301L);
        st.setLearningStage(2);
        st.setEnrollDate(LocalDate.of(2026, 9, 1));
        st.setIdCardNo("420102199901011234");

        SysSchool school = new SysSchool();
        school.setId(10L);
        school.setName("星辰驾校");

        SysCoach coach = new SysCoach();
        coach.setId(301L);
        coach.setUserId(401L);
        SysUser coachUser = buildUser(401L, "coach01", Roles.COACH, 10L);
        coachUser.setNickname("张教练");

        when(userMapper.selectById(101L)).thenReturn(user);
        when(userMapper.selectById(401L)).thenReturn(coachUser);
        when(studentMapper.selectOne(any())).thenReturn(st);
        when(schoolMapper.selectById(10L)).thenReturn(school);
        when(coachMapper.selectById(301L)).thenReturn(coach);
        when(reviewMapper.countByStudentUserId(101L)).thenReturn(0L);

        SecurityUser secUser = new SecurityUser(101L, "stu01", "", Roles.STUDENT, 10L, true);
        // Blank idCardNo leaves existing ID card intact
        UserProfileVO vo1 = profileService.updateMyProfile(secUser, objectMapper.readTree("""
                {
                  "nickname": "学员小明",
                  "phone": "13800138000",
                  "email": "xiaoming@example.com",
                  "avatar": "https://cdn.example.com/a.png",
                  "idCardNo": ""
                }
                """));
        assertThat(vo1.getNickname()).isEqualTo("学员小明");
        assertThat(vo1.getPhone()).isEqualTo("13800138000");
        assertThat(vo1.getAvatar()).isEqualTo("https://cdn.example.com/a.png");
        assertThat(vo1.getSchoolName()).isEqualTo("星辰驾校");
        assertThat(vo1.getCoachName()).isEqualTo("张教练");
        assertThat(vo1.getIdCardMasked()).isEqualTo("4201**********1234");
        assertThat(st.getIdCardNo()).isEqualTo("420102199901011234");
        verify(listCache, never()).clear();

        // Non-blank valid 18-digit idCardNo encrypts cipher+hash, overwrites legacy column with 4+4 mask
        UserProfileVO vo2 = profileService.updateMyProfile(secUser, objectMapper.readTree("""
                {
                  "nickname": "学员小明",
                  "idCardNo": "11010120001212123x"
                }
                """));
        assertThat(st.getIdCardNo()).isEqualTo("1101**********123X");
        assertThat(st.getIdCardMasked()).isEqualTo("1101**********123X");
        assertThat(st.getIdCardCipher()).startsWith("ENC:v1:");
        assertThat(st.getIdCardHash()).hasSize(64);
        assertThat(piiCryptoService.decryptIdCard(st.getIdCardCipher(), PiiCryptoService.AAD_STUDENT))
                .isEqualTo("11010120001212123X");
        assertThat(vo2.getIdCardMasked()).isEqualTo("1101**********123X");
    }

    @Test
    void coachAndSchoolProfileUpdatesPersistRoleFieldsAndEvictPublicSchoolCaches() throws Exception {
        // COACH
        SysUser coachUser = buildUser(401L, "coach01", Roles.COACH, 10L);
        SysCoach coach = new SysCoach();
        coach.setId(301L);
        coach.setUserId(401L);
        coach.setSchoolId(10L);
        SysSchool school = new SysSchool();
        school.setId(10L);
        school.setName("星辰驾校");
        school.setShortName("星辰");
        school.setUserId(501L);

        when(userMapper.selectById(401L)).thenReturn(coachUser);
        when(coachMapper.selectOne(any())).thenReturn(coach);
        when(schoolMapper.selectById(10L)).thenReturn(school);

        SecurityUser secCoach = new SecurityUser(401L, "coach01", "", Roles.COACH, 10L, true);
        UserProfileVO coachVo = profileService.updateMyProfile(secCoach, objectMapper.readTree("""
                {
                  "nickname": "张金牌教练",
                  "phone": "13900139000",
                  "licenseNo": "JZ-2026-0088",
                  "specialty": "C1 科目二/科目三",
                  "intro": "8年教龄，耐心细致"
                }
                """));
        assertThat(coachVo.getCoachLicenseNo()).isEqualTo("JZ-2026-0088");
        assertThat(coachVo.getCoachSpecialty()).isEqualTo("C1 科目二/科目三");
        assertThat(coachVo.getCoachIntro()).isEqualTo("8年教龄，耐心细致");
        assertThat(coachVo.getSchoolName()).isEqualTo("星辰驾校");
        verify(coachMapper).updateById(coach);
        verify(listCache, times(1)).clear();
        verify(rankingsCache, times(1)).clear();
        verify(detailCache, times(1)).clear();

        // SCHOOL
        SysUser schoolUser = buildUser(501L, "school01", Roles.SCHOOL, 10L);
        when(userMapper.selectById(501L)).thenReturn(schoolUser);
        when(schoolMapper.selectOne(any())).thenReturn(school);

        SecurityUser secSchool = new SecurityUser(501L, "school01", "", Roles.SCHOOL, 10L, true);
        UserProfileVO schoolVo = profileService.updateMyProfile(secSchool, objectMapper.readTree("""
                {
                  "nickname": "星辰校长",
                  "shortName": "星辰旗舰校",
                  "city": "武汉市",
                  "address": "光谷大道88号",
                  "contactName": "王老师",
                  "contactPhone": "027-88886666",
                  "contactEmail": "service@xingchen.cn",
                  "workHours": "08:00-20:00",
                  "priceC1": 3680,
                  "priceC2": 3980
                }
                """));
        assertThat(schoolVo.getSchoolProfile()).isNotNull();
        assertThat(schoolVo.getSchoolProfile().getShortName()).isEqualTo("星辰旗舰校");
        assertThat(schoolVo.getSchoolProfile().getPriceC1()).isEqualByComparingTo(new BigDecimal("3680"));
        assertThat(schoolVo.getSchoolProfile().getPriceC2()).isEqualByComparingTo(new BigDecimal("3980"));
        verify(schoolMapper).updateById(school);
        verify(listCache, times(2)).clear();
        verify(rankingsCache, times(2)).clear();
        verify(detailCache, times(2)).clear();
    }

    @Test
    void rejectsMassAssignmentSystemFieldsCrossRoleFieldsAndUnsafeFormats() throws Exception {
        SysUser studentUser = buildUser(101L, "stu01", Roles.STUDENT, 10L);
        when(userMapper.selectById(101L)).thenReturn(studentUser);
        SecurityUser secStudent = new SecurityUser(101L, "stu01", "", Roles.STUDENT, 10L, true);

        // System fields rejected with 400
        String[] forbiddenSystemPayloads = {
                "{\"nickname\":\"小明\",\"roleCode\":\"ADMIN\"}",
                "{\"nickname\":\"小明\",\"schoolId\":99}",
                "{\"nickname\":\"小明\",\"status\":0}",
                "{\"nickname\":\"小明\",\"tokenVersion\":99}",
                "{\"nickname\":\"小明\",\"username\":\"hacker\"}",
                "{\"nickname\":\"小明\",\"password\":\"123456\"}",
                "{\"nickname\":\"小明\",\"id\":1}",
                // Cross-role fields rejected with 400
                "{\"nickname\":\"小明\",\"priceC1\":100}",
                "{\"nickname\":\"小明\",\"licenseNo\":\"FAKE\"}"
        };
        for (String payload : forbiddenSystemPayloads) {
            assertThatThrownBy(() -> profileService.updateMyProfile(secStudent, objectMapper.readTree(payload)))
                    .isInstanceOf(BusinessException.class)
                    .hasMessageContaining("不允许修改系统字段或非当前角色字段");
        }

        // Unsafe avatar javascript: XSS rejected
        assertThatThrownBy(() -> profileService.updateMyProfile(secStudent, objectMapper.readTree("""
                {"nickname":"小明","avatar":"javascript:alert(1)"}
                """)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("头像地址");

        // Invalid phone rejected
        assertThatThrownBy(() -> profileService.updateMyProfile(secStudent, objectMapper.readTree("""
                {"nickname":"小明","phone":"12345"}
                """)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("手机号格式");

        // ADMIN rejects coach field
        SysUser adminUser = buildUser(1L, "admin", Roles.ADMIN, null);
        when(userMapper.selectById(1L)).thenReturn(adminUser);
        SecurityUser secAdmin = new SecurityUser(1L, "admin", "", Roles.ADMIN, null, true);
        assertThatThrownBy(() -> profileService.updateMyProfile(secAdmin, objectMapper.readTree("""
                {"nickname":"超级管理员","intro":"越界字段"}
                """)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不允许修改系统字段或非当前角色字段");
    }

    @Test
    void changePasswordValidatesOldPasswordIncrementsTokenVersionAndRevokesOldJwtImmediately() throws Exception {
        SysUser user = buildUser(101L, "stu01", Roles.STUDENT, 10L);
        user.setPassword(passwordEncoder.encode("oldPass123"));
        user.setTokenVersion(2);
        when(userMapper.selectById(101L)).thenReturn(user);
        when(studentMapper.selectOne(any())).thenReturn(null);

        SecurityUser secUser = new SecurityUser(101L, "stu01", "", Roles.STUDENT, 10L, true);
        String oldToken = jwtUtils.createToken(101L, Roles.STUDENT, 10L, 2);

        // Wrong current password -> 400
        ChangePasswordRequest wrongOld = new ChangePasswordRequest();
        wrongOld.setCurrentPassword("wrongPass");
        wrongOld.setNewPassword("newPass456");
        assertThatThrownBy(() -> profileService.changeMyPassword(secUser, wrongOld))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("当前密码不正确");

        // Same password -> 400
        ChangePasswordRequest samePass = new ChangePasswordRequest();
        samePass.setCurrentPassword("oldPass123");
        samePass.setNewPassword("oldPass123");
        assertThatThrownBy(() -> profileService.changeMyPassword(secUser, samePass))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不能与当前密码相同");

        // Valid change -> tokenVersion incremented to 3, password updated, fresh JWT returned
        ChangePasswordRequest okReq = new ChangePasswordRequest();
        okReq.setCurrentPassword("oldPass123");
        okReq.setNewPassword("newStrongPass99");
        LoginResponse resp = profileService.changeMyPassword(secUser, okReq);

        assertThat(user.getTokenVersion()).isEqualTo(3);
        assertThat(passwordEncoder.matches("newStrongPass99", user.getPassword())).isTrue();
        assertThat(resp.getToken()).isNotBlank().isNotEqualTo(oldToken);
        verify(userMapper).updateById(user);
        verify(refreshTokenMapper).revokeAllByUserId(101L);

        // Real JwtAuthFilter immediately rejects old token (tv=2 != db tv=3) and accepts new token (tv=3)
        JwtAuthFilter filter = new JwtAuthFilter(jwtUtils, objectMapper, userMapper, schoolMapper);

        MockHttpServletRequest oldReq = new MockHttpServletRequest("GET", "/api/auth/me");
        oldReq.addHeader("Authorization", "Bearer " + oldToken);
        MockHttpServletResponse oldRes = new MockHttpServletResponse();
        FilterChain oldChain = mock(FilterChain.class);
        filter.doFilter(oldReq, oldRes, oldChain);
        assertThat(oldRes.getContentAsString()).contains("登录已失效");
        verifyNoInteractions(oldChain);

        SecurityContextHolder.clearContext();
        MockHttpServletRequest newReq = new MockHttpServletRequest("GET", "/api/auth/me");
        newReq.addHeader("Authorization", "Bearer " + resp.getToken());
        MockHttpServletResponse newRes = new MockHttpServletResponse();
        FilterChain newChain = mock(FilterChain.class);
        filter.doFilter(newReq, newRes, newChain);
        verify(newChain).doFilter(any(), any());
    }

    @Test
    void authControllerExposesGetPutMeAndPutPasswordEndpoints() throws Exception {
        SysUser adminUser = buildUser(1L, "admin", Roles.ADMIN, null);
        adminUser.setPassword(passwordEncoder.encode("admin123"));
        adminUser.setTokenVersion(0);
        when(userMapper.selectById(1L)).thenReturn(adminUser);

        SecurityUser secAdmin = new SecurityUser(1L, "admin", "", Roles.ADMIN, null, true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(secAdmin, null, secAdmin.getAuthorities()));

        AuthController controller = new AuthController(authService, profileService);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        mvc.perform(get("/auth/me"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.username").value("admin"));

        mvc.perform(put("/auth/me")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nickname\":\"平台总管\",\"email\":\"admin@jiakao.com\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.nickname").value("平台总管"));

        mvc.perform(put("/auth/password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"admin123\",\"newPassword\":\"adminNew99\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.token").isNotEmpty());
    }

    private static SysUser buildUser(Long id, String username, String roleCode, Long schoolId) {
        SysUser u = new SysUser();
        u.setId(id);
        u.setUsername(username);
        u.setNickname(username);
        u.setRoleCode(roleCode);
        u.setSchoolId(schoolId);
        u.setStatus(1);
        u.setTokenVersion(0);
        u.setCreateTime(LocalDateTime.of(2026, 8, 1, 9, 0));
        return u;
    }
}
