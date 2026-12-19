package com.jiakao.ydt.agent.graph.model;

import com.jiakao.ydt.agent.model.StudentPreferences;

/**
 * 服务端规范化后的图执行请求。
 *
 * <p>它<strong>只</strong>承载服务端已经认可的字段：图 ID、运行记录用的 agentType、内部目标、
 * 规范化后的任务文本、时间窗口与学生侧的 subject/topK。客户端 JSON 里可能出现的
 * {@code studentId}/{@code userId}/{@code tool}/{@code retries} 等字段在解析阶段就被丢弃，
 * 不可能经由本记录进入图执行——身份与工具白名单分别来自登录主体与角色卡。</p>
 *
 * <p><b>两个入口各有一个服务端工厂</b>：{@link #forStudent} 与 {@link #forRole}。它们由
 * {@code DrivingAdviceAgentService}/{@code RoleAgentRuntime} 调用，入参是已经过服务端校验的
 * DTO 字段；{@code AgentGraphExecutionService} 还会再用服务端目录复核 graphId，
 * 因此“客户端指定图或工具”在这条链路上没有入口。</p>
 *
 * <p><b>兼容构造器</b>：Task 4 的两参形状（graphId + input）保留给图注册表与既有测试装配，
 * M3 字段一律为 {@code null}，由执行服务补齐/校验。</p>
 *
 * @param graphId      服务端选定的图 ID；{@code null}/空串表示"由执行服务从服务端目录选定"，
 *                     非空值会被执行服务<strong>复核</strong>（不一致直接拒绝）
 * @param agentType    运行记录使用的 agentType（学生 {@code STUDENT_DRIVING}，角色为 enum 名）
 * @param goal         内部目标（学生固定 {@code STUDY_PLAN}，角色为分析类型名）
 * @param input        规范化后的任务文本（已脱敏、限长）
 * @param periodDays   时间窗口；{@code null} 表示由执行服务取后端缺省
 *                     （{@value com.jiakao.ydt.agent.graph.runtime.AgentGraphExecutionService#DEFAULT_PERIOD_DAYS}
 *                     天）。HTTP 边界上的 {@code RoleAgentRequestParser} 在客户端不给周期时会先按分析
 *                     类型补齐同一个缺省，因此 {@code null} 通常只出现在服务端直接调用
 * @param subject      学生侧科目（1 或 4）；角色入口为 {@code null}
 * @param topK         学生侧证据条数；角色入口为 {@code null}
 * @param analysisType       角色分析类型名；学生入口为 {@code null}（它同时是"这是学生入口"的判据）
 * @param studentPreferences 学员端个性化备考偏好；旧请求与角色入口为 {@code null}
 */
public record AgentGraphRequest(
        String graphId,
        String agentType,
        String goal,
        String input,
        Integer periodDays,
        Integer subject,
        Integer topK,
        String analysisType,
        StudentPreferences studentPreferences) {

    public AgentGraphRequest {
        input = input == null ? "" : input;
    }

    /** 兼容八参构造器（无个性化偏好）。 */
    public AgentGraphRequest(
            String graphId,
            String agentType,
            String goal,
            String input,
            Integer periodDays,
            Integer subject,
            Integer topK,
            String analysisType) {
        this(graphId, agentType, goal, input, periodDays, subject, topK, analysisType, null);
    }

    /** Task 4 的两参兼容形状；M3 字段由执行服务补齐。 */
    public AgentGraphRequest(String graphId, String input) {
        this(graphId, null, null, input, null, null, null, null, null);
    }

    /**
     * 学生公开入口的服务端请求：目标固定为内部目标，图由服务端常量给出。
     *
     * @param goal       内部目标（例如 {@code STUDY_PLAN}）
     * @param input      用户目标文本（只作为图输入，不参与身份或工具选择）
     * @param windowDays 客户端窗口；{@code null} 时执行服务取后端缺省
     *                   （{@value com.jiakao.ydt.agent.graph.runtime.AgentGraphExecutionService#DEFAULT_PERIOD_DAYS}
     *                   天，与 365 天的演示窗口一致）
     * @param subject    服务端校验过的科目（1 或 4）
     * @param topK       服务端校验过的证据条数
     */
    public static AgentGraphRequest forStudent(String goal, String input, Integer windowDays,
                                               Integer subject, Integer topK) {
        return forStudent(goal, input, windowDays, subject, topK, null);
    }

    /**
     * 学生公开入口的服务端请求（携带可选个性化偏好）。
     */
    public static AgentGraphRequest forStudent(String goal, String input, Integer windowDays,
                                               Integer subject, Integer topK,
                                               StudentPreferences preferences) {
        return new AgentGraphRequest(null, null, goal, input, windowDays, subject, topK, null, preferences);
    }

    /**
     * 角色入口的服务端请求：图 ID 来自服务端目录映射，{@code analysisType} 只描述目标。
     */
    public static AgentGraphRequest forRole(String graphId, String agentType, String analysisType,
                                            String focus, Integer periodDays) {
        return new AgentGraphRequest(graphId, agentType, analysisType, focus, periodDays,
                null, null, analysisType, null);
    }

    /** 是否为角色入口（角色入口一定带分析类型；学生入口的分析类型为空）。 */
    public boolean roleEntrance() {
        return analysisType != null && !analysisType.isBlank();
    }

    /** 补齐服务端选定的图 ID（学生入口的 graphId 在构造期还不知道）。 */
    public AgentGraphRequest withGraphId(String resolvedGraphId) {
        return new AgentGraphRequest(resolvedGraphId, agentType, goal, input, periodDays,
                subject, topK, analysisType, studentPreferences);
    }

    /** 补齐规范化后的任务文本与窗口。 */
    public AgentGraphRequest withNormalized(String normalizedInput, int resolvedPeriodDays) {
        return new AgentGraphRequest(graphId, agentType, goal, normalizedInput, resolvedPeriodDays,
                subject, topK, analysisType, studentPreferences);
    }

    /** 补齐运行记录使用的 agentType 与图 ID。 */
    public AgentGraphRequest withEntrance(String resolvedGraphId, String resolvedAgentType) {
        return new AgentGraphRequest(resolvedGraphId, resolvedAgentType, goal, input, periodDays,
                subject, topK, analysisType, studentPreferences);
    }
}
