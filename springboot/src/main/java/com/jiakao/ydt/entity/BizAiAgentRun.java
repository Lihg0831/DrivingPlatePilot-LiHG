package com.jiakao.ydt.entity;

import com.baomidou.mybatisplus.annotation.IdType;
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
    private LocalDateTime expiresAt;
    private LocalDateTime completedAt;
    private Long durationMs;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
