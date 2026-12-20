package com.jiakao.ydt.agent.graph.l2;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * SPEC-04 FR-04-06 / §13 / T4-4：四角色最终作者的结构化 JSON 章节契约（唯一权威来源）。
 *
 * <p>每个图的章节键与标题严格与 {@code agent-graphs.yml} 及 {@code AgentGraphResultAssembler} 对齐，
 * 生成的 JSON Schema 指导文案完全静态、确定性，可直接放入 {@code StablePrefixPromptBuilder}
 * 的静态系统前缀以最大化 Prompt Cache 命中。</p>
 */
public final class StructuredAuthorContract {

    public static final String STUDENT_GRAPH_ID = "student_driving_graph";
    public static final String COACH_GRAPH_ID = "coach_teaching_graph";
    public static final String SCHOOL_GRAPH_ID = "school_operation_graph";
    public static final String ADMIN_GRAPH_ID = "admin_governance_graph";

    public static final String CONTRACT_V1 = "v1";
    public static final String CONTRACT_V2 = "v2";

    public record SectionSpec(String key, String title) {
    }

    private static final List<SectionSpec> STUDENT_V2_SECTIONS = List.of(
            new SectionSpec("diagnosis_overview", "学情诊断与现状定位"),
            new SectionSpec("personalized_response", "针对你的备考要求"),
            new SectionSpec("weakness_breakdown", "薄弱环节深度拆解"),
            new SectionSpec("schedule_plan", "分阶段量化备考排期"),
            new SectionSpec("targeted_drills", "专项练习与防丢分技巧"),
            new SectionSpec("next_actions", "下一步行动"));

    private static final List<SectionSpec> COACH_V2_SECTIONS = List.of(
            new SectionSpec("roster_overview", "名下学员整体画像"),
            new SectionSpec("unqualified_students", "不合格与高风险学员诊断"),
            new SectionSpec("targeted_guidance", "理论与实操分类带教方案"),
            new SectionSpec("next_actions", "下一步跟进与提醒计划"));

    private static final List<SectionSpec> SCHOOL_V2_SECTIONS = List.of(
            new SectionSpec("school_overview", "本校运营与教学总览"),
            new SectionSpec("unqualified_coaches", "预警教练多维诊断"),
            new SectionSpec("student_progress_and_exams", "学员进度与同科复考分析"),
            new SectionSpec("governance_actions", "近期督导与整改行动"));

    private static final Map<String, List<SectionSpec>> SECTIONS_BY_GRAPH;
    private static final Map<String, String> SCHEMA_INSTRUCTIONS;
    private static final String STUDENT_V2_SCHEMA_INSTRUCTION;
    private static final String COACH_V2_SCHEMA_INSTRUCTION;
    private static final String SCHOOL_V2_SCHEMA_INSTRUCTION;

    static {
        Map<String, List<SectionSpec>> map = new LinkedHashMap<>();
        map.put(STUDENT_GRAPH_ID, List.of(
                new SectionSpec("daily_volume", "每日题量"),
                new SectionSpec("review_frequency", "复习频次"),
                new SectionSpec("wrong_type_dist", "错题类型分布"),
                new SectionSpec("weak_chapter_dist", "薄弱章节分布"),
                new SectionSpec("targeted_practice", "针对性练习动作"),
                new SectionSpec("daily_advice", "每日练习建议"),
                new SectionSpec("next_actions", "下一步行动")));
        map.put(COACH_GRAPH_ID, List.of(
                new SectionSpec("teaching_focus", "本期教学重点"),
                new SectionSpec("student_groups", "按优先级排序的学员分组建议"),
                new SectionSpec("training_actions", "每个重点对应的训练动作"),
                new SectionSpec("review_rhythm", "复习节奏")));
        map.put(SCHOOL_GRAPH_ID, List.of(
                new SectionSpec("operation_conclusion", "运营结论"),
                new SectionSpec("priority_issues", "优先级问题清单"),
                new SectionSpec("data_coverage", "数据覆盖范围")));
        map.put(ADMIN_GRAPH_ID, List.of(
                new SectionSpec("governance_conclusion", "治理结论"),
                new SectionSpec("risk_levels", "风险分级"),
                new SectionSpec("evidence_sources", "证据来源"),
                new SectionSpec("recommended_handling", "建议处置"),
                new SectionSpec("data_coverage", "数据覆盖范围"),
                new SectionSpec("ai_orchestration_notes", "AI 治理检查中与本次编排自身相关的观察")));
        SECTIONS_BY_GRAPH = Collections.unmodifiableMap(map);

        Map<String, String> schemas = new LinkedHashMap<>();
        for (Map.Entry<String, List<SectionSpec>> entry : map.entrySet()) {
            schemas.put(entry.getKey(), buildSchemaInstruction(entry.getValue()));
        }
        SCHEMA_INSTRUCTIONS = Collections.unmodifiableMap(schemas);
        STUDENT_V2_SCHEMA_INSTRUCTION = buildStudentV2SchemaInstruction(STUDENT_V2_SECTIONS);
        COACH_V2_SCHEMA_INSTRUCTION = buildSchemaInstruction(COACH_V2_SECTIONS);
        SCHOOL_V2_SCHEMA_INSTRUCTION = buildSchemaInstruction(SCHOOL_V2_SECTIONS);
    }

    private StructuredAuthorContract() {
    }

    public static boolean isSupportedGraph(String graphId) {
        return graphId != null && SECTIONS_BY_GRAPH.containsKey(graphId);
    }

    public static List<SectionSpec> sectionsFor(String graphId) {
        if (graphId == null) {
            return List.of();
        }
        return SECTIONS_BY_GRAPH.getOrDefault(graphId, List.of());
    }

    public static List<SectionSpec> sectionsFor(String graphId, String version) {
        if (isV2(version)) {
            if (STUDENT_GRAPH_ID.equals(graphId)) {
                return STUDENT_V2_SECTIONS;
            }
            if (COACH_GRAPH_ID.equals(graphId)) {
                return COACH_V2_SECTIONS;
            }
            if (SCHOOL_GRAPH_ID.equals(graphId)) {
                return SCHOOL_V2_SECTIONS;
            }
        }
        return sectionsFor(graphId);
    }

    /**
     * 返回该图静态、确定性、高缓存命中的结构化 JSON 输出契约说明（默认 v1）。
     */
    public static String jsonSchemaInstruction(String graphId) {
        String schema = graphId == null ? null : SCHEMA_INSTRUCTIONS.get(graphId);
        if (schema == null) {
            throw new IllegalArgumentException("不支持的图 ID: " + graphId);
        }
        return schema;
    }

    /**
     * 返回指定版本的结构化 JSON 输出契约说明；仅对 {@code student_driving_graph + v2} 返回 v2 六节双域契约，
     * 其余图与版本统一委托 v1。
     */
    public static String jsonSchemaInstruction(String graphId, String version) {
        if (isV2(version)) {
            if (STUDENT_GRAPH_ID.equals(graphId)) {
                return STUDENT_V2_SCHEMA_INSTRUCTION;
            }
            if (COACH_GRAPH_ID.equals(graphId)) {
                return COACH_V2_SCHEMA_INSTRUCTION;
            }
            if (SCHOOL_GRAPH_ID.equals(graphId)) {
                return SCHOOL_V2_SCHEMA_INSTRUCTION;
            }
        }
        return jsonSchemaInstruction(graphId);
    }

    private static boolean isV2(String version) {
        return version != null && CONTRACT_V2.equalsIgnoreCase(version.trim());
    }

    private static String buildSchemaInstruction(List<SectionSpec> specs) {
        StringBuilder sb = new StringBuilder();
        sb.append("请严格只返回一个合法 JSON 对象（不要在 JSON 之外输出解释文字），结构如下：\n");
        sb.append("{\n");
        sb.append("  \"headline\": \"不超过40字的一句话通俗核心结论（仅引用服务端真实数字与事实）\",\n");
        sb.append("  \"plainActions\": [\"不超过3条大白话只读行动建议（复练/复习/复核/核对/观察/记录）\"],\n");
        sb.append("  \"sections\": [\n");
        for (int i = 0; i < specs.size(); i++) {
            SectionSpec spec = specs.get(i);
            sb.append("    {\"key\": \"").append(spec.key())
                    .append("\", \"title\": \"").append(spec.title())
                    .append("\", \"markdown\": \"本节正文（不得包含一级或二级标题行；多条对象或步骤用 Markdown 列表逐条换行，数字逐字照抄服务端事实）\"}");
            if (i < specs.size() - 1) {
                sb.append(',');
            }
            sb.append('\n');
        }
        sb.append("  ]\n");
        sb.append("}\n");
        sb.append("硬性规则：\n");
        sb.append("1. sections 必须且只能包含上述全部 ").append(specs.size())
                .append(" 个固定 key，禁止遗漏、重复或自创任何其他 key；\n");
        sb.append("2. 每个 section 的 markdown 必须非空，严格遵守共享写作契约与只读动作口径，键值数字必须与服务端事实严格成对匹配；\n");
        sb.append("3. 排版易读要求：涉及多名学员、多位教练、多个问题项或分优先级/分步骤说明时，必须使用 Markdown 列表（如 `- **姓名/优先级**：简洁要点` 或 `1. **步骤**：...`）并在每条之间用 \\n 换行，严禁把多个对象用分号挤在同一段大块文字里；\n");
        sb.append("4. 严禁自行计算求和、均值、百分比或虚构姓名/状态/天数；末节正文必须以中文句末标点（。！？）收尾。");
        return sb.toString();
    }

    private static String buildStudentV2SchemaInstruction(List<SectionSpec> specs) {
        StringBuilder sb = new StringBuilder();
        sb.append("请严格只返回一个合法 JSON 对象（不要在 JSON 之外输出解释文字），结构如下：\n");
        sb.append("{\n");
        sb.append("  \"headline\": \"不超过40字的一句话通俗核心结论（可引用服务端事实与计划预算数字）\",\n");
        sb.append("  \"plainActions\": [\"不超过3条大白话只读行动建议（可引用服务端计划预算中的每日时长、题量或倒计时）\"],\n");
        sb.append("  \"sections\": [\n");
        for (int i = 0; i < specs.size(); i++) {
            SectionSpec spec = specs.get(i);
            sb.append("    {\"key\": \"").append(spec.key())
                    .append("\", \"title\": \"").append(spec.title())
                    .append("\", \"markdown\": \"本节正文（不得包含一级或二级标题行；分条内容用 Markdown 列表与 \\n 换行）\"}");
            if (i < specs.size() - 1) {
                sb.append(',');
            }
            sb.append('\n');
        }
        sb.append("  ]\n");
        sb.append("}\n");
        sb.append("硬性规则（分节双域数字门禁）：\n");
        sb.append("1. sections 必须且只能包含上述全部 ").append(specs.size())
                .append(" 个固定 key，禁止遗漏、重复或自创任何其他 key；每个 section 的 markdown 必须非空；\n");
        sb.append("2. weakness_breakdown（薄弱环节深度拆解）仅允许引用服务端数据库事实与条件知识证据中的数字，")
                .append("严禁出现任何每日题量、每日时长、阶段天数或倒计时等计划预算数字，且章节名与错题数必须严格成对匹配；\n");
        sb.append("3. diagnosis_overview（学情诊断与现状定位）仅允许引用服务端数据库事实及诊断时效数")
                .append("（距考天数、平均每题耗时秒数、大套模拟均时），不得混入每日题量配额；\n");
        sb.append("4. personalized_response、schedule_plan、targeted_drills、next_actions 以及 headline、plainActions ")
                .append("允许逐字引用服务端事实与「服务端已测算可执行计划预算」中的数字（每日分钟数、每日总题量、错题复练配额、")
                .append("专项练习配额、每周模拟次数、阶段起止天数、及格线与稳妥线），但严禁自行计算、改写或编造任何未给出的数字；\n");
        sb.append("5. 严禁出现具体题号（如题N/第N题/题号N）、数据库表名、隐私信息或写操作指令（提交/审批/预约/删除/修改状态）；\n");
        sb.append("6. 末节 next_actions（下一步行动）必须写成 3–4 条编号只读行动步骤（复练/复习/模拟/核对/观察/记录），")
                .append("并以中文句末标点（。！？）完整收尾。");
        return sb.toString();
    }
}
