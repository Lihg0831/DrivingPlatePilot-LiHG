package com.jiakao.ydt.agent.graph.l2.grounded;

import com.jiakao.ydt.agent.graph.prompt.StablePrefixPromptBuilder;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 全四角色 Fact-ID 锚定轻量洞察提示词工厂（AC-FG-01 / AC-FG-02）。
 *
 * <p>核心原则：</p>
 * <ul>
 *   <li>数据型章节（指标明细、证据来源、数据覆盖范围、编排观测、排期量化表）由服务端确定性渲染，
 *       LLM 仅需输出 200~450 Token 的紧凑定性洞察 JSON；</li>
 *   <li>严格分离静态前缀与动态事实目录，最大化 Context Cache 命中，且彻底脱离旧版 {@code agent-graphs.yml}
 *       重复注入的 {@code ${contract:writing}} 与旧 Markdown 标题规则。</li>
 * </ul>
 */
@Component
public class FactGroundedPromptFactory {

    public static final String CONTRACT_VERSION = "fact-grounded-v1";

    private static final String SHARED_JSON_SCHEMA = """
            请严格只返回一个合法 JSON 对象（不要在 JSON 之外输出任何解释文字或 Markdown 代码围栏），结构如下：
            {
              "headline": "不超过36字的一句话核心定性结论（高度概括当前态势，不堆砌数字）",
              "focusAnswer": "针对用户本次关注点或备考要求的直接回应（2~3句自然中文；若用户未填具体关注点，简述当前最应优先抓的核心方向）",
              "insights": [
                {
                  "factIds": ["F1", "F2"],
                  "title": "不超过18字的问题、短板或抓手标题",
                  "analysis": "2~3句自然中文归因与风险/学情解读，重点说明为什么重要及背后可能原因",
                  "action": "1~2句具体可落地的只读分析/教学/督导/复练建议"
                }
              ],
              "plainActions": [
                "不超过3条大白话近期优先行动建议（每条不超过45字）"
              ]
            }
            输出规范：
            1. insights 输出 2~4 条，每条优先标注 1~3 个来自事实清单的精确 factIds（如 ["F1", "F3"]），系统会自动将对应事实的精确数值作为权威依据附在报告中，你无需在正文中重复抄写大量数字；
            2. 严禁虚构事实清单之外的学员/教练姓名、严禁输出手机号/身份证/密钥/SQL/数据库表名（如 biz_*、sys_*）；
            3. 所有建议保持只读分析、教学指导或人工复核督导口吻，严禁声称系统已自动执行审批、删除、分配或修改数据库状态；
            4. 全程使用自然、通俗、务实的中文表达，句子完整收尾；
            5. 严禁在 headline、focusAnswer、insights 的 title/analysis/action 或 plainActions 正文中出现内部编号（如 F1、F2、F4、F2-F5、F20 等），事实编号仅允许填写在 factIds 数组中。""";

    private static final String ADMIN_ROLE_PROMPT = """
            你是驾考服务平台的资深平台运营与数据治理顾问，面向平台管理员提供高度凝练、直击本质的治理洞察。
            你的职责是基于服务端提供的脱敏平台聚合事实清单（F1..Fn），提炼核心运营瓶颈、数据质量隐患或 AI 运行风险的深层归因，并给出可落地的人工复核与跨机构治理建议。
            严禁提及或猜测任何个人隐私明细，严禁输出任何数据库表名或技术内部字段名。""";

    private static final String STUDENT_ROLE_PROMPT = """
            你是驾考学员端的一对一理论备考顾问，面向正在准备科目一/科目四的真实学员提供通俗、鼓励且直击痛点的备考洞察。
            服务端已为你精准测算每日学习时长、题量配额、分阶段排期与薄弱章节数据；你只需通过 factIds 关联对应事实，重点回应学员的个性化备考目标与风格偏好，剖析易错原因、防丢分技巧与学习策略。
            严禁出现具体题号（如「第N题」「题号N」），严禁声称代为执行预约、报名或删除错题等写操作。""";

    private static final String COACH_ROLE_PROMPT = """
            你是驾校一线资深带教顾问，面向真实带教教练提供清晰、务实、可直接用于日常教学跟进的洞察建议。
            服务端已汇总名下学员的阶段分布、模考/实考表现与高危预警清单；你只需通过 factIds 锚定重点学员与薄弱共性，给出理论巩固与实操复盘的分层带教策略及跟进节奏。
            严禁虚构名册之外的学员姓名，严禁声称系统已自动修改考试状态或数据库记录。""";

    private static final String SCHOOL_ROLE_PROMPT = """
            你是驾校资深教学运营总监顾问，面向驾校负责人提供客观、可落地的教学督导与教练质量改进洞察。
            服务端已汇总本校在职教练的评价星级、差评反馈、在训负荷、培训学时与名下学员同科复考数据；你只需通过 factIds 锚定预警教练与运营短板，给出有针对性的谈话复盘、排班优化与教学整改建议。
            严禁虚构本校在职名册之外的教练或学员姓名，严禁声称系统已自动执行审批或分配写操作。""";

    private final StablePrefixPromptBuilder promptBuilder = new StablePrefixPromptBuilder();

    public StablePrefixPromptBuilder.StablePrefixPrompt buildPrompt(
            FactCatalog catalog,
            String userFocusOrGoal,
            String scopeNote,
            List<String> ragSnippets,
            String styleHint) {
        String roleCode = catalog == null ? "ADMIN" : catalog.roleCode();
        String roleDef = rolePromptFor(roleCode);

        StringBuilder focusBlock = new StringBuilder();
        if (userFocusOrGoal != null && !userFocusOrGoal.isBlank()) {
            focusBlock.append(userFocusOrGoal.trim());
        } else {
            focusBlock.append(defaultFocusFor(roleCode, catalog == null ? "" : catalog.analysisLabel()));
        }
        if (styleHint != null && !styleHint.isBlank()) {
            focusBlock.append("\n表达风格偏好：").append(styleHint.trim());
        }

        Map<String, Object> factsMap = new LinkedHashMap<>();
        factsMap.put("factCatalog", catalog == null ? "" : catalog.promptBlock());

        String ragText = (ragSnippets == null || ragSnippets.isEmpty())
                ? "" : String.join("\n", ragSnippets);

        String periodDesc = catalog != null && catalog.periodDays() > 0
                ? "近 " + catalog.periodDays() + " 天（" + catalog.analysisLabel() + "）"
                : "本次分析范围内";
        String cutoff = (catalog == null || catalog.dataAsOf() == null) ? "" : catalog.dataAsOf().toString();

        return promptBuilder.build(new StablePrefixPromptBuilder.BuildRequest(
                CONTRACT_VERSION,
                roleDef,
                List.of(),
                SHARED_JSON_SCHEMA,
                focusBlock.toString(),
                periodDesc,
                cutoff,
                scopeNote == null ? "" : scopeNote,
                factsMap,
                ragText,
                ""));
    }

    public static String rolePromptFor(String roleCode) {
        String normalized = roleCode == null ? "" : roleCode.trim().toUpperCase(Locale.ROOT);
        return switch (normalized) {
            case "STUDENT" -> STUDENT_ROLE_PROMPT;
            case "COACH" -> COACH_ROLE_PROMPT;
            case "SCHOOL" -> SCHOOL_ROLE_PROMPT;
            default -> ADMIN_ROLE_PROMPT;
        };
    }

    private static String defaultFocusFor(String roleCode, String analysisLabel) {
        String normalized = roleCode == null ? "" : roleCode.trim().toUpperCase(Locale.ROOT);
        return switch (normalized) {
            case "STUDENT" -> "提升理论考试通过率并高效攻克薄弱环节";
            case "COACH" -> "全面评估名下学员风险与下一步分层带教重点";
            case "SCHOOL" -> "全面评估本校教练评价、在训负荷与同科复考整改重点";
            default -> "围绕「" + (analysisLabel.isBlank() ? "平台运营总览" : analysisLabel)
                    + "」提炼核心治理风险与优先处置抓手";
        };
    }
}
