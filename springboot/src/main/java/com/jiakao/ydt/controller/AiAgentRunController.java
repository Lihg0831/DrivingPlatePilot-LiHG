package com.jiakao.ydt.controller;

import com.jiakao.ydt.agent.sse.AgentRunEventHub;
import com.jiakao.ydt.ai.history.AiAgentRunService;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.AiAgentProperties;
import com.jiakao.ydt.dto.aihistory.AiAgentRunDetail;
import com.jiakao.ydt.dto.aihistory.AiAgentRunListResponse;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.SecurityUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.lang.Nullable;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Agent 运行历史（设计 §8.4）：列表（含页面恢复用的状态过滤）、运行详情与删除（设计 §5-W6）。
 *
 * <p><b>身份只来自登录主体</b>：每个入口都只把 {@link SecurityUtils#requireUser()} 交给
 * {@link AiAgentRunService}，控制器<strong>没有</strong> ownerId/userId/roleCode 入参，因此客户端
 * 无法指定他人或别的角色；服务层的查询与删除条件始终带 {@code user_id} + {@code role_code}。
 * 不属于当前身份的运行读/删回来都是 {@code Agent 运行不存在或无权访问}（不是空结果）。</p>
 */
@RestController
@RequestMapping("/ai/agent-runs")
public class AiAgentRunController {

    private final AiAgentRunService service;
    private final AiAgentProperties properties;
    private final AgentRunEventHub eventHub;

    @Autowired
    public AiAgentRunController(
            AiAgentRunService service,
            @Nullable AiAgentProperties properties,
            @Nullable AgentRunEventHub eventHub) {
        this.service = service;
        this.properties = properties;
        this.eventHub = eventHub;
    }

    public AiAgentRunController(AiAgentRunService service) {
        this(service, null, null);
    }

    /**
     * 历史列表。
     *
     * <p>页面恢复用 <code>agentType=...&amp;status=RUNNING&amp;pageSize=1</code> 读取"最近一条仍在跑的
     * 运行"。{@code status} 省略时行为与 Task 16 之前逐字一致（不过滤状态）；非法状态是边界错误。</p>
     */
    @GetMapping
    public R<AiAgentRunListResponse> list(
            @RequestParam String agentType,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize,
            @RequestParam(required = false) String status) {
        return R.ok(service.list(SecurityUtils.requireUser(), agentType, page, pageSize, status));
    }

    /**
     * 运行详情：{@code graphId}/{@code delivery}/{@code orchestration}/{@code trajectory} 都在其中；
     * 已过期的 {@code RUNNING} 行由服务层先 {@code recoverStale} 收成 {@code FAILED} 再返回。
     */
    @GetMapping("/{id}")
    public R<AiAgentRunDetail> detail(@PathVariable Long id) {
        return R.ok(service.detail(SecurityUtils.requireUser(), id));
    }

    /**
     * 单次运行的 SSE 实时进度流（SPEC-04 FR-04-07 / §14.1）：仅承载安全进度事件与终态唤醒，
     * 最终权威结果仍由 {@link #detail(Long)} 读取。
     */
    @GetMapping(value = "/{id}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter events(@PathVariable Long id) {
        SecurityUser user = SecurityUtils.requireUser();
        if (!isStreamProgressEnabled() || eventHub == null) {
            throw new BusinessException(503, "实时进度流未开启，请使用轮询查看进度");
        }
        AiAgentRunDetail detail = service.detail(user, id);
        return eventHub.subscribe(
                detail.id(),
                user.getId(),
                user.getRoleCode(),
                detail.status(),
                detail.degraded(),
                detail.durationMs(),
                detail.graphId(),
                detail.errorMessage());
    }

    private boolean isStreamProgressEnabled() {
        return properties != null
                && properties.getGraph() != null
                && properties.getGraph().isStreamProgressEnabled();
    }

    /**
     * 删除一条历史运行（设计 §5-W6）。
     *
     * <p><b>与两个读入口同形状</b>：路径上只有运行 ID，服务层拿到的身份仍然只有
     * {@link SecurityUtils#requireUser()}，没有 ownerId/userId/roleCode 入参，因此客户端无法指定
     * 要删的是谁的记录（服务层的删除条件始终带 {@code user_id} + {@code role_code}）。</p>
     *
     * <p>不属于当前身份的运行是 {@code Agent 运行不存在或无权访问}；<em>真的</em>还在跑的运行是
     * {@code 本次分析仍在进行中，无法删除}——两种拒绝必须能分辨，否则用户会以为记录丢了。</p>
     */
    @DeleteMapping("/{id}")
    public R<Void> delete(@PathVariable Long id) {
        service.delete(SecurityUtils.requireUser(), id);
        return R.ok();
    }
}
