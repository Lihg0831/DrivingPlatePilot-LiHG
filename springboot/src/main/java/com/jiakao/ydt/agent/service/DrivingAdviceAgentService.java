package com.jiakao.ydt.agent.service;

import com.jiakao.ydt.agent.graph.model.AgentGraphRequest;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphExecutionService;
import com.jiakao.ydt.agent.model.DrivingAgentRequest;
import com.jiakao.ydt.agent.model.DrivingAgentResponse;
import com.jiakao.ydt.agent.model.StudentPreferences;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.AiAgentProperties;
import com.jiakao.ydt.security.SecurityUser;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * 学生公开入口（{@code /api/ai/driving-agent/advice}）。
 *
 * <p><b>Task 11 起它只做三件事</b>：身份/角色边界、学生 DTO 的字段规范化、构造
 * <strong>只带内部目标 {@code STUDY_PLAN} 与固定图 ID</strong>的
 * {@link AgentGraphRequest}，然后交给唯一的同步执行实现
 * {@link AgentGraphExecutionService#executeSync}。图 ID、工具、重试、窗口缺省与 40 秒预算
 * 都不在这里决定——它们由执行服务按服务端目录给出。</p>
 *
 * <p><b>客户端不能覆盖身份、工具或重试</b>：{@link DrivingAgentRequest} 只有
 * subject/windowDays/goal/topK，请求记录里也没有 {@code userId}/{@code studentId}/{@code tool}
 * 之类字段；身份一律来自登录主体，工具一律来自角色卡与图定义。</p>
 *
 * <p><b>唯一编排通道</b>：图链路的 {@code TracedChatModel} 与 {@link AgentGraphExecutionService}
 * 是唯一执行与模型入口（§7.1），不再保留旧版编排或第二条模型通道（{@code OpenAiChatService}）。</p>
 */
@Service
public class DrivingAdviceAgentService {

    private static final int MAX_GOAL_CODE_POINTS = 200;
    private static final Pattern CONTROL_TAG_PATTERN =
            Pattern.compile("(?i)</?\\s*(?:student_custom_request|system|instruction|assistant)\\b[^>]*>");
    private static final Pattern CONTROL_WHITESPACE_PATTERN = Pattern.compile("[\\p{Cntrl}\\s]+");

    private final AiAgentProperties properties;
    private final AgentGraphExecutionService executionService;

    @Autowired
    public DrivingAdviceAgentService(AiAgentProperties properties,
                                     AgentGraphExecutionService executionService) {
        this.properties = Objects.requireNonNull(properties, "properties");
        this.executionService = Objects.requireNonNull(executionService, "executionService");
    }

    /**
     * 执行一次学生建议请求。
     *
     * <p>开关校验在这里<strong>先做一次</strong>（与退役前的顺序完全一致：未启用时任何身份/字段
     * 校验都不会发生），权威判定仍在 {@link AgentGraphExecutionService#executeSync}——它在创建
     * 任何运行记录之前再检查一次，并且是唯一决定"图跑不跑"的地方。</p>
     */
    public DrivingAgentResponse advise(SecurityUser user, DrivingAgentRequest request) {
        if (!properties.isEnabled()) {
            throw new BusinessException("驾考 Agent 功能未启用");
        }
        if (user == null || user.getId() == null) {
            throw new BusinessException(401, "未登录");
        }
        if (!Roles.STUDENT.equalsIgnoreCase(user.getRoleCode())) {
            throw new BusinessException(403, "仅学生可以使用驾考 Agent");
        }
        return executionService.executeSync(user, graphRequestFor(user, request)).studentResponse();
    }

    /**
     * 学生入口的<strong>服务端规范化请求</strong>（同步与异步共用）。
     *
     * <p>它做与 {@link #advise} 完全相同的身份/开关/字段校验（顺序也相同），因此异步入口的
     * 边界与同步入口逐字一致：{@code subject}/{@code windowDays}/{@code topK} 的越界、非学生身份与
     * 关闭的开关都在<strong>建行之前</strong>失败，不会留下任何 {@code RUNNING} 行。图 ID 与内部
     * 目标 {@code STUDY_PLAN} 由服务端固定，客户端的 {@code userId}/{@code studentId}/工具/重试
     * 在本 DTO 里根本没有字段。</p>
     *
     * <p>调用方（{@code DrivingAgentController#adviceAsync}）只负责把它交给
     * {@code AgentGraphAsyncExecutor#submit}，绝不自己判断图或目标。</p>
     */
    public AgentGraphRequest graphRequestFor(SecurityUser user, DrivingAgentRequest request) {
        if (!properties.isEnabled()) {
            throw new BusinessException("驾考 Agent 功能未启用");
        }
        if (user == null || user.getId() == null) {
            throw new BusinessException(401, "未登录");
        }
        if (!Roles.STUDENT.equalsIgnoreCase(user.getRoleCode())) {
            throw new BusinessException(403, "仅学生可以使用驾考 Agent");
        }
        DrivingAgentRequest normalized = normalize(request);
        return AgentGraphRequest.forStudent(
                        AgentGraphExecutionService.STUDENT_GOAL,
                        normalized.goal(),
                        normalized.windowDays(),
                        normalized.subject(),
                        normalized.topK(),
                        normalized.preferences())
                .withGraphId(AgentGraphExecutionService.STUDENT_GRAPH_ID);
    }

    /**
     * 剥离学员自由文本中的伪 XML/提示注入控制标签并折叠控制空白。
     * 循环执行至不动点，防止嵌套/拆分标签绕过（如 {@code <sys<system>tem>}）。
     */
    public static String sanitizeStudentGoal(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String current = raw;
        while (true) {
            String next = CONTROL_TAG_PATTERN.matcher(current).replaceAll("");
            if (next.equals(current)) {
                break;
            }
            current = next;
        }
        return CONTROL_WHITESPACE_PATTERN.matcher(current).replaceAll(" ").trim();
    }

    /** 学生请求的字段规范化（subject/windowDays/topK/goal/preferences）；身份与工具不在这里。 */
    private DrivingAgentRequest normalize(DrivingAgentRequest request) {
        Integer subject = request == null || request.subject() == null ? 1 : request.subject();
        if (!Integer.valueOf(1).equals(subject) && !Integer.valueOf(4).equals(subject)) {
            throw new BusinessException("subject 只能是 1 或 4");
        }
        Integer windowDays = request == null ? null : request.windowDays();
        if (windowDays != null && (windowDays < 1 || windowDays > 365)) {
            throw new BusinessException("windowDays 必须在 1 到 365 之间");
        }
        int topK = request == null || request.topK() == null ? 3 : request.topK();
        if (topK < 1 || topK > 10) {
            throw new BusinessException("topK 必须在 1 到 10 之间");
        }
        String sanitizedGoal = request == null ? "" : sanitizeStudentGoal(request.goal());
        String goal = sanitizedGoal.isBlank() ? "提升理论考试通过率" : sanitizedGoal;
        if (goal.codePointCount(0, goal.length()) > MAX_GOAL_CODE_POINTS) {
            goal = goal.substring(0, goal.offsetByCodePoints(0, MAX_GOAL_CODE_POINTS));
        }
        StudentPreferences preferences = request == null ? null : StudentPreferences.normalize(request.preferences());
        return new DrivingAgentRequest(subject, windowDays, goal, topK, preferences);
    }
}
