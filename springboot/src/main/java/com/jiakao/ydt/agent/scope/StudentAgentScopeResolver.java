package com.jiakao.ydt.agent.scope;

import com.jiakao.ydt.agent.graph.tool.GraphToolScope;
import com.jiakao.ydt.agent.role.scope.ScopeUnavailableException;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.security.SecurityUser;
import org.springframework.stereotype.Component;

import java.util.Objects;

/**
 * 学生图的服务端身份边界：只接受 {@code roleCode=STUDENT} 且有 id 的登录主体，
 * 只返回该 id 对应的<strong>本人</strong>范围。
 *
 * <p>解析入参只有 {@link SecurityUser} 与可选的 {@code windowDays}——没有任何客户端可控字段
 * （{@code studentId}/{@code userId}/{@code tool}/{@code retries}）能参与或覆盖这个范围；
 * 因此“越权看别人”在这里不可能发生，而不是靠下游再检查一次。</p>
 *
 * <p>{@code windowDays} 只映射为图链路的 {@code periodDays}：缺省 {@value #DEFAULT_PERIOD_DAYS}
 * （后端默认，前端正常默认 30 天由前端提供），越界值直接拒绝而不是静默裁剪。</p>
 */
@Component
public class StudentAgentScopeResolver {

    /** 学生角色码；图 YAML 的 {@code roleCode} 必须与它一致。 */
    public static final String STUDENT_ROLE_CODE = "STUDENT";

    /**
     * 后端缺省窗口：<strong>365 天</strong>（业务上等于"全部历史"）。
     *
     * <p>2026-09-18 调整（90 → 365）：演示/测试库的数据长期不更新，最近的记录往往落在三个月之前，
     * 90 天窗口会把它们全部滤掉，于是 Agent 拿到空事实、只能输出"当前范围暂无可分析数据"。
     * 缺省取满上限后，四个角色在数据陈旧的环境里同样能读到真实数据。</p>
     */
    public static final int DEFAULT_PERIOD_DAYS = 365;

    /** 与既有请求护栏一致的窗口上下界（1..365 天）。 */
    public static final int MIN_PERIOD_DAYS = 1;
    public static final int MAX_PERIOD_DAYS = 365;

    private static final String SCOPE_LABEL = "当前登录学员本人的数据";

    /**
     * @param user 登录主体（服务端从 JWT/UserDetails 构造）
     * @return 仅指向 {@code user.getId()} 本人、窗口为后端缺省的 {@value #DEFAULT_PERIOD_DAYS} 天的范围
     * @throws ScopeUnavailableException 主体为空、无 id、被禁用或不是学生角色
     */
    public StudentScope resolve(SecurityUser user) {
        return resolve(user, null);
    }

    /**
     * @param user       登录主体
     * @param windowDays 客户端请求窗口（可为 {@code null}）；只有它参与 {@code periodDays} 的取值
     * @return 仅指向 {@code user.getId()} 本人的范围
     * @throws ScopeUnavailableException 身份不可用或不是学生角色
     * @throws BusinessException          {@code windowDays} 越界（1..365）
     */
    public StudentScope resolve(SecurityUser user, Integer windowDays) {
        if (user == null || user.getId() == null) {
            throw new ScopeUnavailableException("当前登录身份不可用");
        }
        if (!user.isEnabled()) {
            throw new ScopeUnavailableException("当前登录身份不可用");
        }
        if (!STUDENT_ROLE_CODE.equalsIgnoreCase(user.getRoleCode())) {
            throw new ScopeUnavailableException("当前角色不是学员，不能使用学员图");
        }
        return new StudentScope(user.getId(), STUDENT_ROLE_CODE, SCOPE_LABEL, periodDays(windowDays));
    }

    /** 服务端窗口规范化：缺省 {@value #DEFAULT_PERIOD_DAYS}，越界拒绝。 */
    public static int periodDays(Integer windowDays) {
        int resolved = windowDays == null ? DEFAULT_PERIOD_DAYS : windowDays;
        if (resolved < MIN_PERIOD_DAYS || resolved > MAX_PERIOD_DAYS) {
            throw new BusinessException("windowDays 必须在 1 到 365 之间");
        }
        return resolved;
    }

    /**
     * 学生本人范围。
     *
     * <p>刻意只有“本人 id + 角色码 + 展示用范围标签 + 规范化窗口”四个组件：没有任何可以覆盖
     * 身份、指出他人或注入工具/重试开关的字段。{@code periodDays} 来自服务端规范化
     * （缺省 {@value #DEFAULT_PERIOD_DAYS}），不是客户端可直接设置的开关。</p>
     */
    public record StudentScope(Long userId, String roleCode, String scopeLabel, Integer periodDays) {

        public StudentScope {
            Objects.requireNonNull(userId, "userId");
            Objects.requireNonNull(roleCode, "roleCode");
            Objects.requireNonNull(scopeLabel, "scopeLabel");
            Objects.requireNonNull(periodDays, "periodDays");
            if (periodDays < MIN_PERIOD_DAYS || periodDays > MAX_PERIOD_DAYS) {
                throw new IllegalArgumentException("periodDays must be in 1..365");
            }
        }

        /**
         * 图链路工具授权使用的身份标签。学生本人范围只映射到学生图范围，因此学生图拿不到
         * 任何角色事实工具。
         */
        public GraphToolScope toolScope() {
            return GraphToolScope.STUDENT_DRIVING;
        }
    }
}
