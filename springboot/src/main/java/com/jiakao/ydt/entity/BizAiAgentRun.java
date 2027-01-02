package com.jiakao.ydt.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("biz_ai_agent_run")
public class BizAiAgentRun {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long userId;
    private String roleCode;
    private String agentType;
    /**
     * 服务端选定的图 ID（{@code student_driving_graph} 等）。历史行没有它，因此可空。
     */
    private String graphId;
    /** 本次运行的角色模型作用域（SPEC-01 §9.2）；历史行为 NULL。 */
    private String modelScopeCode;
    /** 本次运行使用的全局模型配置修订号；环境回退或历史行为 NULL。 */
    private Integer modelGlobalRevision;
    /** 本次运行使用的角色覆盖修订号；无覆盖或历史行为 NULL。 */
    private Integer modelRoleRevision;
    /** 本次运行模型名；历史行为 NULL。 */
    private String modelName;
    /** 本次运行模型地址（仅管理员审计展示，不含 Key）；历史行为 NULL。 */
    private String modelBaseUrl;
    /** 本次运行配置来源（ENV/GLOBAL/ROLE）；历史行为 NULL。 */
    private String modelConfigSource;
    private String title;
    private String requestJson;
    private String resultJson;
    /**
     * 旧工具摘要（兼容列，Task 12 起<strong>不</strong>再是轨迹的权威来源）。
     */
    private String toolTraceJson;
    /**
     * 图轨迹事件数组（脱敏后的 {@code AgentTrajectoryEvent} JSON）。历史行没有它，因此可空。
     */
    private String trajectoryJson;
    private String status;
    private Boolean degraded;
    private String summary;
    private String errorType;
    private String errorMessage;
    private LocalDateTime startedAt;
    /** 进入异步队列的时间；同步运行或历史行为 NULL（SPEC-03 T3-1）。 */
    private LocalDateTime queuedAt;
    /** 异步排队等待耗时（毫秒）；同步运行或历史行为 NULL。 */
    private Long queueWaitMs;
    /** 首次可见反馈耗时（毫秒）；非流式或历史行为 NULL。 */
    private Long firstFeedbackMs;
    /** 模型调用总次数；历史行为 NULL。 */
    private Integer llmCalls;
    /** 工具调用总次数；历史行为 NULL。 */
    private Integer toolCalls;
    /** 输入 Token 合计；历史行为 NULL。 */
    private Long inputTokens;
    /** 输出 Token 合计；历史行为 NULL。 */
    private Long outputTokens;
    /** 缓存命中 Token 合计；Provider 未提供或历史行保持 NULL。 */
    private Long cachedTokens;
    /** Token 来源口径：PROVIDER/ESTIMATE/MIXED；历史行为 NULL。 */
    private String usageSource;
    /** 稳定降级原因码；未降级或历史行为 NULL。 */
    private String degradedReasonCode;
    private LocalDateTime expiresAt;
    /** 分布式执行节点租约持有者标识（显式 SQL 读写，避免旧库缺列影响常规 SELECT）。 */
    @TableField(select = false)
    private String leaseOwner;
    /** 分布式执行节点最近续约心跳时间（显式 SQL 读写）。 */
    @TableField(select = false)
    private LocalDateTime leaseHeartbeatAt;
    /** 分布式执行节点租约到期时间（显式 SQL 读写）。 */
    @TableField(select = false)
    private LocalDateTime leaseExpiresAt;
    private LocalDateTime completedAt;
    private Long durationMs;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
