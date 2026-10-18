package com.jiakao.ydt.agent.planner;

import com.jiakao.ydt.agent.model.DrivingAgentPlan;
import com.jiakao.ydt.agent.model.DrivingAgentRequest;
import com.jiakao.ydt.agent.model.DrivingAgentStep;
import com.jiakao.ydt.agent.tool.DrivingKnowledgeTool;
import com.jiakao.ydt.agent.tool.MockExamStatsTool;
import com.jiakao.ydt.agent.tool.StudentProfileTool;
import com.jiakao.ydt.agent.tool.WrongBookTool;
import com.jiakao.ydt.common.exception.BusinessException;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Deterministic planner for the MVP. A model is not allowed to invent Tool names.
 *
 * <p><b>已退役（Task 11，{@code forRemoval}）</b>：M3 起学生入口
 * （{@code DrivingAdviceAgentService}）只构造内部目标 {@code STUDY_PLAN} 并交给
 * {@code AgentGraphExecutionService} 执行 {@code student_driving_graph}，因此本类在
 * <strong>生产链路上没有任何调用者</strong>，也不会出现在任何正常或降级路径上（设计 §13.1）。</p>
 *
 * <p><b>只供测试夹具使用</b>：既有的确定性单元测试（例如 {@code DrivingAgentWorkflowTest}）
 * 直接构造它来锁定计划形状。禁止把生产入口接回本类——图链路的护栏、预算、事实门禁与轨迹
 * 都不经过它。</p>
 *
 * @deprecated 生产入口已改为统一图执行服务；本类仅供测试夹具使用，将在后续版本移除。
 */
@Deprecated(forRemoval = true)
@Component
public class DrivingAgentPlanner {

    public DrivingAgentPlan plan(DrivingAgentRequest request) {
        if (request == null || (request.subject() != null
                && !Integer.valueOf(1).equals(request.subject())
                && !Integer.valueOf(4).equals(request.subject()))) {
            throw new BusinessException("subject 只能是 1 或 4");
        }
        Integer subject = request.subject() == null ? 1 : request.subject();
        String goal = request.goal() == null || request.goal().isBlank()
                ? "提升理论考试通过率"
                : request.goal().trim();
        String query = subjectLabel(subject) + "理论练习、易错题和重点知识。用户目标：" + limit(goal, 160);

        List<DrivingAgentStep> steps = new ArrayList<>();
        steps.add(new DrivingAgentStep(StudentProfileTool.NAME, Map.of()));
        steps.add(new DrivingAgentStep(MockExamStatsTool.NAME, Map.of()));
        steps.add(new DrivingAgentStep(WrongBookTool.NAME, Map.of()));
        steps.add(new DrivingAgentStep(DrivingKnowledgeTool.NAME, Map.of("query", query)));
        Map<String, Object> finalInput = new LinkedHashMap<>();
        finalInput.put("goal", goal);
        steps.add(new DrivingAgentStep("FINAL_ADVICE", finalInput));
        return new DrivingAgentPlan(subject, "读取学员理论练习数据并补充题库证据", steps);
    }

    private String limit(String value, int maxLength) {
        return value.length() <= maxLength ? value : value.substring(0, maxLength);
    }

    private String subjectLabel(Integer subject) {
        return Integer.valueOf(4).equals(subject) ? "科目四" : "科目一";
    }
}
