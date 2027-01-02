package com.jiakao.ydt.agent.graph.l2.strategy;

import com.jiakao.ydt.agent.coach.CoachStudentDetailFacts;
import com.jiakao.ydt.agent.coach.CoachStudentMonitorEngine;
import com.jiakao.ydt.agent.graph.l2.L2GraphExecutionPipeline;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.tool.DrivingAgentToolContext;
import com.jiakao.ydt.agent.tool.MockExamStatsTool;
import com.jiakao.ydt.agent.model.DrivingAgentRequest;
import com.jiakao.ydt.config.IntegrationProperties;
import com.jiakao.ydt.entity.BizMockExam;
import com.jiakao.ydt.mapper.BizMockExamMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.service.OfficialExamScheduleService;
import com.jiakao.ydt.service.QuestionQueryService;
import com.jiakao.ydt.util.AmapSigUtil;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class M1CollaboratorsAndStrategyTest {

    @Test
    void amapSigUtilSortsParametersIgnoresEmptyAndExistingSig() {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("zKey", "last");
        params.put("aKey", "first");
        params.put("empty", "");
        params.put("nullVal", null);
        params.put("sig", "old-sig");

        String sig = AmapSigUtil.sign(params, "sec123");
        assertThat(sig).hasSize(32).matches("^[0-9a-f]{32}$");
        assertThat(sig).isEqualTo(AmapSigUtil.sign(Map.of("aKey", "first", "zKey", "last"), "sec123"));

        AmapSigUtil.appendSig(params, "  sec123 ");
        assertThat(params.get("sig")).isEqualTo(sig);
    }

    @Test
    void mockExamStatsToolParsesStringAndBooleanCorrectFlagsViaJackson() {
        BizMockExamMapper mapper = mock(BizMockExamMapper.class);
        QuestionQueryService queryService = mock(QuestionQueryService.class);
        BizMockExam exam = new BizMockExam();
        exam.setUserId(1L);
        exam.setSubject(1);
        exam.setScore(85);
        exam.setTotalCount(100);
        exam.setDurationSec(600);
        exam.setCreateTime(LocalDateTime.now().minusDays(1));
        exam.setDetailJson("""
                [
                  {"question_id": 101, "correct": false},
                  {"questionId": "102", "right": "false"},
                  {"questionId": 103, "correct": true}
                ]
                """);
        when(mapper.selectList(any())).thenReturn(List.of(exam));
        when(queryService.mapByIds(any())).thenReturn(Map.of());

        MockExamStatsTool tool = new MockExamStatsTool(mapper, queryService);
        SecurityUser user = new SecurityUser(1L, "stu", "", "STUDENT", null, true);
        MockExamStatsTool.Stats stats = tool.execute(new DrivingAgentToolContext(
                user, new DrivingAgentRequest(1, 30, "test", 3), Map.of()));

        assertThat(stats.wrongQuestionIds()).containsExactlyInAnyOrder(101L, 102L);
    }

    @Test
    void officialExamScheduleServiceDegradesCleanlyOnUnreachableUrl() {
        IntegrationProperties props = new IntegrationProperties();
        props.setOfficialExamScheduleUrl("http://127.0.0.1:1/unreachable#anchor");
        OfficialExamScheduleService service = new OfficialExamScheduleService(props);

        var info = service.getInfo();
        assertThat(info.getRemoteReachable()).isFalse();
        assertThat(info.getProbeBaseUrl()).isEqualTo("http://127.0.0.1:1/unreachable");
        assertThat(info.getOfficialPageUrl()).contains("#anchor");
    }

    @Test
    void fallbackTextCatalogProducesNonEmptyChineseTemplatesAndL2PipelineKeepsFacadeSize() {
        assertThat(L2FallbackTextCatalog.studentNoDataMarkdown(1)).contains("科目一").contains("模拟");
        assertThat(L2FallbackTextCatalog.coachV2NoDataMarkdown()).contains("名下学员整体画像");
        assertThat(L2FallbackTextCatalog.schoolV2NoDataMarkdown(3)).contains("3");

        CoachStudentDetailFacts.Snapshot emptySnap = new CoachStudentDetailFacts.Snapshot(
                1L, 2L, null, 30, LocalDateTime.now(), List.of());
        CoachStudentMonitorEngine.MonitorReport emptyReport =
                new CoachStudentMonitorEngine().evaluate(emptySnap, RoleAgentAnalysisType.STUDENT_RISK_REVIEW, LocalDate.now());
        assertThat(L2FallbackTextCatalog.coachV2FallbackMarkdown(emptySnap, emptyReport))
                .contains("名下学员整体画像");

        assertThat(L2GraphExecutionPipeline.class.getDeclaredClasses())
                .anyMatch(c -> c.getSimpleName().equals("L2Outcome"));
    }
}
