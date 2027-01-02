package com.jiakao.ydt.agent.dashboard;

import com.jiakao.ydt.agent.admin.AdminGovernanceReport;
import com.jiakao.ydt.agent.assembly.FactGate;
import com.jiakao.ydt.agent.assembly.RolePresentationProfile;
import com.jiakao.ydt.agent.coach.CoachStudentDetailFacts;
import com.jiakao.ydt.agent.coach.CoachStudentMonitorEngine;
import com.jiakao.ydt.agent.dashboard.strategy.AdminDashboardBuilder;
import com.jiakao.ydt.agent.dashboard.strategy.CoachDashboardBuilder;
import com.jiakao.ydt.agent.dashboard.strategy.DashboardAssemblerSupport;
import com.jiakao.ydt.agent.dashboard.strategy.SchoolDashboardBuilder;
import com.jiakao.ydt.agent.dashboard.strategy.StudentDashboardBuilder;
import com.jiakao.ydt.agent.graph.l2.DeterministicFactSnapshot;
import com.jiakao.ydt.agent.model.StudentPreferences;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisResponse;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.agent.school.SchoolCoachMonitorEngine;
import com.jiakao.ydt.agent.school.SchoolCoachQualityFacts;
import com.jiakao.ydt.agent.student.StudentDiagnosticSummary;
import com.jiakao.ydt.agent.student.StudentPlanBudget;
import com.jiakao.ydt.agent.tool.MockExamStatsTool;
import com.jiakao.ydt.agent.tool.WrongBookTool;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Objects;

/**
 * SPEC-04 FR-04-10 / §13.3 / AC-04-12：服务端确定性业务看板装配器（角色策略门面委托）。
 *
 * <p>严格保证：</p>
 * <ul>
 *   <li>{@code metricCards} 与 {@code chartSeries} 中的全部数字 100% 逐字来源于服务端事实，绝不由模型计算或编造；</li>
 *   <li>管理员（{@code ADMIN_GOVERNANCE}）严格只消费聚合行（{@code facts.aggregates()}），零个人 PII；</li>
 *   <li>无数据（{@code NO_DATA}）与部分降级均产出清晰、通俗、非空的中文看板。</li>
 * </ul>
 */
@Component
public class BusinessDashboardAssembler {

    private final StudentDashboardBuilder studentBuilder = new StudentDashboardBuilder();
    private final CoachDashboardBuilder coachBuilder = new CoachDashboardBuilder();
    private final SchoolDashboardBuilder schoolBuilder = new SchoolDashboardBuilder();
    private final AdminDashboardBuilder adminBuilder = new AdminDashboardBuilder();

    // ------------------------------------------------------------------
    // STUDENT dashboard
    // ------------------------------------------------------------------

    public BusinessDashboardView assembleStudent(
            DeterministicFactSnapshot.StudentFactsSnapshot snapshot,
            int subject,
            String verifiedHeadline,
            List<String> verifiedPlainActions) {
        Objects.requireNonNull(snapshot, "snapshot");
        return assembleStudent(
                snapshot.examStats(),
                snapshot.wrongBook(),
                snapshot.degraded(),
                subject,
                verifiedHeadline,
                verifiedPlainActions);
    }

    public BusinessDashboardView assembleStudent(
            MockExamStatsTool.Stats examStats,
            WrongBookTool.Result wrongBook,
            boolean degraded,
            int subject,
            String verifiedHeadline,
            List<String> verifiedPlainActions) {
        return studentBuilder.assembleV1(
                examStats, wrongBook, degraded, subject, verifiedHeadline, verifiedPlainActions);
    }

    public BusinessDashboardView assembleStudentV2(
            DeterministicFactSnapshot.StudentFactsSnapshot snapshot,
            StudentDiagnosticSummary diagnostic,
            StudentPlanBudget budget,
            StudentPreferences prefs,
            int subject,
            String verifiedHeadline,
            List<String> verifiedPlainActions) {
        return studentBuilder.assembleV2(
                snapshot, diagnostic, budget, prefs, subject, verifiedHeadline, verifiedPlainActions);
    }

    // ------------------------------------------------------------------
    // ROLE dashboards (COACH / SCHOOL / ADMIN)
    // ------------------------------------------------------------------

    public BusinessDashboardView assembleRole(
            RoleAgentType agentType,
            RoleAgentAnalysisType analysisType,
            RoleAgentFactBundle facts,
            RoleAgentAnalysisResponse response,
            String verifiedHeadline,
            List<String> verifiedPlainActions) {
        Objects.requireNonNull(agentType, "agentType");

        boolean noData = FactGate.hasNoUsableFacts(agentType, facts)
                || (response != null && "NO_DATA".equals(response.resultState()));
        if (noData) {
            return noDataRoleDashboard(agentType, verifiedHeadline, verifiedPlainActions);
        }

        return switch (agentType) {
            case COACH_TEACHING -> coachBuilder.assembleV1(facts, response, verifiedHeadline, verifiedPlainActions);
            case SCHOOL_OPERATION -> schoolBuilder.assembleV1(facts, response, verifiedHeadline, verifiedPlainActions);
            case ADMIN_GOVERNANCE -> adminBuilder.assembleV1(facts, response, verifiedHeadline, verifiedPlainActions);
        };
    }

    public BusinessDashboardView assembleCoachV2(
            CoachStudentDetailFacts.Snapshot snapshot,
            CoachStudentMonitorEngine.MonitorReport report,
            RoleAgentAnalysisType analysisType,
            String verifiedHeadline,
            List<String> verifiedPlainActions) {
        return coachBuilder.assembleV2(snapshot, report, analysisType, verifiedHeadline, verifiedPlainActions);
    }

    public BusinessDashboardView assembleSchoolV2(
            SchoolCoachQualityFacts.Snapshot snapshot,
            SchoolCoachMonitorEngine.MonitorReport report,
            RoleAgentAnalysisType analysisType,
            String verifiedHeadline,
            List<String> verifiedPlainActions) {
        return schoolBuilder.assembleV2(snapshot, report, analysisType, verifiedHeadline, verifiedPlainActions);
    }

    public BusinessDashboardView assembleAdminV2(
            RoleAgentAnalysisType analysisType,
            RoleAgentFactBundle facts,
            AdminGovernanceReport report,
            String verifiedHeadline,
            List<String> verifiedPlainActions) {
        return adminBuilder.assembleV2(analysisType, facts, report, verifiedHeadline, verifiedPlainActions);
    }

    private BusinessDashboardView noDataRoleDashboard(
            RoleAgentType agentType,
            String verifiedHeadline,
            List<String> verifiedPlainActions) {
        String defaultHeadline = RolePresentationProfile.forAgentType(agentType).noDataHeadline();
        List<String> defaultActions = List.of("待业务数据产生后重新发起分析");
        return new BusinessDashboardView(
                new BusinessDashboardView.StatusBadge(
                        BusinessDashboardView.LEVEL_NO_DATA, "暂无分析数据",
                        DashboardAssemblerSupport.pickHeadline(verifiedHeadline, defaultHeadline)),
                List.of(),
                List.of(),
                List.of(),
                DashboardAssemblerSupport.resolvePlainActions(verifiedPlainActions, defaultActions));
    }
}
