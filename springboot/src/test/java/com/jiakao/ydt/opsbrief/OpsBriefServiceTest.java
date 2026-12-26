package com.jiakao.ydt.opsbrief;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.modelconfig.AgentModelClientCache;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigSource;
import com.jiakao.ydt.agent.modelconfig.AgentModelProvider;
import com.jiakao.ydt.agent.modelconfig.AgentModelResolver;
import com.jiakao.ydt.agent.modelconfig.AgentModelScope;
import com.jiakao.ydt.agent.modelconfig.ResolvedAgentModelConfig;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.opsbrief.config.OpsBriefProperties;
import com.jiakao.ydt.opsbrief.dto.OpsBriefRequest;
import com.jiakao.ydt.opsbrief.dto.OpsBriefVO;
import com.jiakao.ydt.opsbrief.service.OpsBriefFactCollector;
import com.jiakao.ydt.opsbrief.service.OpsBriefService;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OpsBriefServiceTest {

    private OpsBriefFactCollector factCollector;
    private SysSchoolMapper schoolMapper;
    private OpsBriefProperties properties;
    private AgentModelResolver modelResolver;
    private AgentModelClientCache clientCache;
    private ObjectMapper objectMapper;
    private Clock fixedClock;

    @BeforeEach
    void setUp() {
        factCollector = mock(OpsBriefFactCollector.class);
        schoolMapper = mock(SysSchoolMapper.class);
        properties = new OpsBriefProperties();
        properties.setRefreshCooldownSeconds(30);
        modelResolver = mock(AgentModelResolver.class);
        clientCache = mock(AgentModelClientCache.class);
        objectMapper = new ObjectMapper().findAndRegisterModules();
        fixedClock = Clock.fixed(Instant.parse("2026-12-26T12:00:00Z"), ZoneId.of("Asia/Shanghai"));
    }

    @Test
    void enforcesRoleScopeAndFocusCodePointLength() {
        OpsBriefService svc = new OpsBriefService(
                factCollector, schoolMapper, properties, null, null, null, objectMapper, fixedClock);

        SecurityUser student = new SecurityUser(10L, "stu", "", Roles.STUDENT, 1L, true);
        assertThatThrownBy(() -> svc.generateBrief(student, new OpsBriefRequest("WEEKLY", null, false)))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(403);

        SecurityUser unboundSchool = new SecurityUser(20L, "sch", "", Roles.SCHOOL, null, true);
        assertThatThrownBy(() -> svc.generateBrief(unboundSchool, new OpsBriefRequest("WEEKLY", null, false)))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(403);

        SecurityUser admin = new SecurityUser(1L, "admin", "", Roles.ADMIN, null, true);
        String overFocus = "关".repeat(121);
        assertThatThrownBy(() -> svc.generateBrief(admin, new OpsBriefRequest("WEEKLY", overFocus, false)))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(400);
    }

    @Test
    void filtersInvalidFactIdsAndSafetyViolationsUsesLruCacheAndEnforcesCooldown() {
        SecurityUser schoolUser = new SecurityUser(21L, "school1", "", Roles.SCHOOL, 5L, true);
        SysSchool school = new SysSchool();
        school.setId(5L);
        school.setShortName("蓝天驾校");
        when(schoolMapper.selectById(5L)).thenReturn(school);

        OpsBriefFactCollector.CollectedLedger ledger = sampleLedger("SCHOOL", "蓝天驾校", "fp-v1");
        when(factCollector.collect(eq("SCHOOL"), eq(5L), eq("蓝天驾校"), eq("WEEKLY"), any()))
                .thenReturn(ledger);

        ChatModel chatModel = mock(ChatModel.class);
        ResolvedAgentModelConfig cfg = new ResolvedAgentModelConfig(
                AgentModelScope.SCHOOL, AgentModelProvider.OPENAI_COMPATIBLE,
                "https://example.com/v1", "qwen-plus", "sk-test", "fp", "https://example.com",
                1, 1, 1, AgentModelConfigSource.ROLE);
        when(modelResolver.resolve(Roles.SCHOOL)).thenReturn(cfg);
        when(clientCache.getOrCreate(eq(cfg), any())).thenReturn(chatModel);
        when(chatModel.call(any(Prompt.class))).thenReturn(new ChatResponse(List.of(new Generation(
                new AssistantMessage("""
                        {
                          "headline": "蓝天驾校本周报名与约车整体向好",
                          "highlights": [
                            {"title":"报名增长","detail":"新增报名实现正增长","factIds":["[F1]","F99"]},
                            {"title":"伪造写操作","detail":"系统已自动为您审批并删除了异常排班记录","factIds":["F2"]}
                          ],
                          "risks": [
                            {"title":"未知事实","detail":"完全没有合法ID","factIds":["F88"]}
                          ],
                          "actions": [
                            {"priority":"P0","action":"优先回访待审报名学员","ownerHint":"招生负责人","factIds":["f1"]}
                          ]
                        }
                        """)))));

        OpsBriefService svc = new OpsBriefService(
                factCollector, schoolMapper, properties, modelResolver, clientCache, null, objectMapper, fixedClock);

        // 1st call: LLM generates, filters invalid factId F99 & unsafe write-claim item, falls back risks to deterministic
        OpsBriefVO first = svc.generateBrief(schoolUser, new OpsBriefRequest("WEEKLY", "重点关注13800138000转化", false));
        assertThat(first.source()).isEqualTo(OpsBriefVO.SOURCE_LLM);
        assertThat(first.cached()).isFalse();
        assertThat(first.highlights()).hasSize(1);
        assertThat(first.highlights().get(0).factIds()).containsExactly("F1");
        assertThat(first.risks()).isNotEmpty(); // fell back to deterministic because F88 was invalid
        assertThat(first.actions().get(0).factIds()).containsExactly("F1");
        assertThat(first.markdownReport())
                .contains("| `F1` |")
                .doesNotContain("13800138000");

        // 2nd call (same fingerprint, forceRefresh=false): hits 5-min LRU cache with 0 additional LLM calls
        OpsBriefVO cached = svc.generateBrief(schoolUser, new OpsBriefRequest("WEEKLY", "重点关注13800138000转化", false));
        assertThat(cached.cached()).isTrue();
        verify(chatModel, times(1)).call(any(Prompt.class));

        // 3rd call (forceRefresh=true) acquires cooldown and calls LLM once more; 4th forceRefresh hits 30s cooldown
        OpsBriefVO refreshed = svc.generateBrief(schoolUser, new OpsBriefRequest("WEEKLY", "重点关注13800138000转化", true));
        assertThat(refreshed.cooldownRemainingSeconds()).isZero();
        verify(chatModel, times(2)).call(any(Prompt.class));

        OpsBriefVO cooled = svc.generateBrief(schoolUser, new OpsBriefRequest("WEEKLY", "重点关注13800138000转化", true));
        assertThat(cooled.cooldownRemainingSeconds()).isEqualTo(30);
        verify(chatModel, times(2)).call(any(Prompt.class));
    }

    @Test
    void rejectsFabricatedNumbersPiiAndRawTablesAndFallsBackToRuleWhenAllInsightsRejected() {
        SecurityUser admin = new SecurityUser(1L, "admin", "", Roles.ADMIN, null, true);
        OpsBriefFactCollector.CollectedLedger ledger = sampleLedger("ADMIN", "全平台", "fp-admin-1");
        when(factCollector.collect(eq("ADMIN"), eq(null), eq("全平台"), eq("WEEKLY"), any()))
                .thenReturn(ledger);

        ChatModel chatModel = mock(ChatModel.class);
        ResolvedAgentModelConfig cfg = new ResolvedAgentModelConfig(
                AgentModelScope.ADMIN, AgentModelProvider.OPENAI_COMPATIBLE,
                "https://example.com/v1", "qwen-plus", "sk-test", "fp", "https://example.com",
                1, 1, 1, AgentModelConfigSource.ROLE);
        when(modelResolver.resolve(Roles.ADMIN)).thenReturn(cfg);
        when(clientCache.getOrCreate(eq(cfg), any())).thenReturn(chatModel);

        OpsBriefService svc = new OpsBriefService(
                factCollector, schoolMapper, properties, modelResolver, clientCache, null, objectMapper, fixedClock);

        // Case 1: All LLM slots violate numeric / PII / table-name / Fact-ID gates -> MUST fall back to SOURCE_RULE
        when(chatModel.call(any(Prompt.class))).thenReturn(new ChatResponse(List.of(new Generation(
                new AssistantMessage("""
                        {
                          "headline": "全平台本周暴涨 300% 突破 500 人",
                          "highlights": [
                            {"title":"伪造数字","detail":"报名暴涨 300%，新增突破 500 人","factIds":["F1"]},
                            {"title":"泄露表名","detail":"查询 biz_enrollment 表发现增长","factIds":["F1"]}
                          ],
                          "risks": [
                            {"title":"泄露手机号","detail":"请回访 13800138000 了解情况","factIds":["F2"]}
                          ],
                          "actions": [
                            {"priority":"P0","action":"投入 999 万预算推广","ownerHint":"市场部","factIds":["F1"]}
                          ]
                        }
                        """)))));

        OpsBriefVO allRejected = svc.generateBrief(admin, new OpsBriefRequest("WEEKLY", "核查异常", false));
        assertThat(allRejected.source()).isEqualTo(OpsBriefVO.SOURCE_RULE);
        assertThat(allRejected.headline()).doesNotContain("300%").doesNotContain("500");
        assertThat(allRejected.markdownReport())
                .doesNotContain("300%")
                .doesNotContain("biz_enrollment")
                .doesNotContain("13800138000")
                .doesNotContain("[已隐藏]")
                .doesNotContain("系统数据表");

        // Case 2: Valid ledger numbers (12, 50%) + allowed action SLA (24h) pass while fabricated item is dropped
        when(chatModel.call(any(Prompt.class))).thenReturn(new ChatResponse(List.of(new Generation(
                new AssistantMessage("""
                        {
                          "headline": "全平台近 7 天新增报名 12 人，整体稳中向好",
                          "highlights": [
                            {"title":"报名增长","detail":"本期新增报名 12 人，较上期增长 50%","factIds":["F1"]},
                            {"title":"夸大编造","detail":"转化率高达 88.8%","factIds":["F1"]}
                          ],
                          "risks": [
                            {"title":"越界编号","detail":"无有效依据","factIds":["F99"]}
                          ],
                          "actions": [
                            {"priority":"P0","action":"24 小时内跟进待审核的 3 名学员","ownerHint":"招生运营","factIds":["F1"]}
                          ]
                        }
                        """)))));

        OpsBriefVO partialAccepted = svc.generateBrief(admin, new OpsBriefRequest("WEEKLY", "看增长", false));
        assertThat(partialAccepted.source()).isEqualTo(OpsBriefVO.SOURCE_LLM);
        assertThat(partialAccepted.headline()).contains("12 人");
        assertThat(partialAccepted.highlights()).hasSize(1);
        assertThat(partialAccepted.highlights().get(0).detail()).contains("12 人");
        assertThat(partialAccepted.actions()).hasSize(1);
        assertThat(partialAccepted.actions().get(0).action()).contains("24 小时");
    }

    private static OpsBriefFactCollector.CollectedLedger sampleLedger(String scopeType, String scopeName, String fp) {
        List<OpsBriefVO.BriefFactItem> facts = List.of(
                new OpsBriefVO.BriefFactItem("F1", "新增报名", "12 人", "8 人", "+50.00%（+4）", "UP", "待审核 3 人，已通过 9 人"),
                new OpsBriefVO.BriefFactItem("F2", "练车预约", "30 次", "25 次", "+20.00%（+5）", "UP", "完成/签到 28 次（履约率 93.33%），取消 2 次"),
                new OpsBriefVO.BriefFactItem("F6", "学员评价", "5 条", "4 条", "+25.00%（+1）", "UP", "综合星级 4.70 星，好评率 100.00%，低星预警 0 条")
        );
        List<OpsBriefFactCollector.MetricSignal> signals = List.of(
                new OpsBriefFactCollector.MetricSignal("F1", "新增报名", 12, 8, 3),
                new OpsBriefFactCollector.MetricSignal("F2", "练车预约", 30, 25, 2),
                new OpsBriefFactCollector.MetricSignal("F6", "学员评价", 5, 4, 0)
        );
        return new OpsBriefFactCollector.CollectedLedger(
                scopeType, scopeName, "WEEKLY", 7, "近 7 天周度经营简报",
                LocalDate.of(2026, 12, 20), LocalDate.of(2026, 12, 26),
                facts,
                new OpsBriefVO.BriefReviewTagsVO(4.7, 5, List.of("耐心细致"), List.of(), "口碑良好"),
                signals,
                fp);
    }
}
