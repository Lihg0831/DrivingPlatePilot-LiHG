package com.jiakao.ydt.sandbox.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.dto.LoginResponse;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.sandbox.dto.SandboxRoleOptionVO;
import com.jiakao.ydt.sandbox.dto.SandboxStatusVO;
import com.jiakao.ydt.sandbox.dto.SandboxSwitchVO;
import com.jiakao.ydt.service.AuthService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * {@code dev/demo} 沙箱五角色快速切换服务：
 * <ul>
 *   <li>{@code GUEST} 返回无令牌游客态（跳转门户首页 {@code /}）；</li>
 *   <li>{@code STUDENT/COACH/SCHOOL/ADMIN} 签发真实 Access JWT + Refresh Token + {@code UserProfileVO}。</li>
 * </ul>
 */
@Service
@Profile({"dev", "demo"})
@ConditionalOnProperty(prefix = "app.sandbox", name = "enabled", havingValue = "true", matchIfMissing = false)
public class SandboxRoleService {

    public static final String ROLE_GUEST = "GUEST";

    private static final List<SandboxRoleOptionVO> ROLE_OPTIONS = List.of(
            new SandboxRoleOptionVO(ROLE_GUEST, "游客", "", "/"),
            new SandboxRoleOptionVO(Roles.STUDENT, "学员", SandboxResetService.DEMO_STUDENT_USERNAME, "/app/my-driving"),
            new SandboxRoleOptionVO(Roles.COACH, "教练", SandboxResetService.DEMO_COACH_USERNAME, "/app/my-students"),
            new SandboxRoleOptionVO(Roles.SCHOOL, "驾校", SandboxResetService.DEMO_SCHOOL_USERNAME, "/app/dashboard"),
            new SandboxRoleOptionVO(Roles.ADMIN, "管理员", SandboxResetService.DEMO_ADMIN_USERNAME, "/app/dashboard")
    );

    private final Environment environment;
    private final SysUserMapper userMapper;
    private final AuthService authService;
    private final SandboxResetService sandboxResetService;

    public SandboxRoleService(
            Environment environment,
            SysUserMapper userMapper,
            AuthService authService,
            SandboxResetService sandboxResetService) {
        this.environment = Objects.requireNonNull(environment, "environment");
        this.userMapper = Objects.requireNonNull(userMapper, "userMapper");
        this.authService = Objects.requireNonNull(authService, "authService");
        this.sandboxResetService = Objects.requireNonNull(sandboxResetService, "sandboxResetService");
    }

    public SandboxStatusVO getStatus() {
        return new SandboxStatusVO(
                true,
                Arrays.asList(environment.getActiveProfiles()),
                sandboxResetService.isResetInProgress(),
                ROLE_OPTIONS
        );
    }

    public SandboxSwitchVO switchRole(String rawRoleCode) {
        if (rawRoleCode == null || rawRoleCode.isBlank()) {
            throw new BusinessException(400, "目标角色不能为空");
        }
        String roleCode = rawRoleCode.trim().toUpperCase(Locale.ROOT);
        if (ROLE_GUEST.equals(roleCode)) {
            return SandboxSwitchVO.builder()
                    .roleCode(ROLE_GUEST)
                    .guest(true)
                    .token(null)
                    .refreshToken(null)
                    .user(null)
                    .defaultRoute("/")
                    .build();
        }
        String demoUsername = switch (roleCode) {
            case Roles.STUDENT -> SandboxResetService.DEMO_STUDENT_USERNAME;
            case Roles.COACH -> SandboxResetService.DEMO_COACH_USERNAME;
            case Roles.SCHOOL -> SandboxResetService.DEMO_SCHOOL_USERNAME;
            case Roles.ADMIN -> SandboxResetService.DEMO_ADMIN_USERNAME;
            default -> throw new BusinessException(400, "不支持的沙箱角色: " + rawRoleCode);
        };

        SysUser user = findActiveUserByUsername(demoUsername);
        if (user == null) {
            sandboxResetService.ensureDemoBaselineIfEmpty();
            user = findActiveUserByUsername(demoUsername);
        }
        if (user == null) {
            user = findFirstActiveUserByRole(roleCode);
        }
        if (user == null) {
            throw new BusinessException(404, "未找到可用的沙箱演示账号，请先点击「重置演示数据」");
        }

        LoginResponse login = authService.refreshLogin(user.getId());
        return SandboxSwitchVO.builder()
                .roleCode(user.getRoleCode())
                .guest(false)
                .token(login.getToken())
                .refreshToken(login.getRefreshToken())
                .user(login.getUser())
                .defaultRoute(defaultRouteFor(user.getRoleCode()))
                .build();
    }

    private SysUser findActiveUserByUsername(String username) {
        return userMapper.selectOne(new LambdaQueryWrapper<SysUser>()
                .eq(SysUser::getUsername, username)
                .eq(SysUser::getStatus, 1)
                .last("LIMIT 1"));
    }

    private SysUser findFirstActiveUserByRole(String roleCode) {
        return userMapper.selectOne(new LambdaQueryWrapper<SysUser>()
                .eq(SysUser::getRoleCode, roleCode)
                .eq(SysUser::getStatus, 1)
                .orderByAsc(SysUser::getId)
                .last("LIMIT 1"));
    }

    public static String defaultRouteFor(String roleCode) {
        if (roleCode == null) {
            return "/";
        }
        return switch (roleCode.trim().toUpperCase(Locale.ROOT)) {
            case Roles.STUDENT -> "/app/my-driving";
            case Roles.COACH -> "/app/my-students";
            case Roles.SCHOOL, Roles.ADMIN -> "/app/dashboard";
            default -> "/";
        };
    }
}
