package com.jiakao.ydt.ai.chatagent;

import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.security.SecurityUser;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Single source of truth for the 13 controlled read-only tools available to the homepage chat agent.
 *
 * <p>All schemas enforce {@code additionalProperties: false} and forbid any identity or SQL parameters.</p>
 */
@Component
public class HomeChatToolCatalog {

    public static final String ROLE_GUEST = "GUEST";
    public static final String ROLE_UNKNOWN = "UNKNOWN";

    public static final String SEARCH_DRIVING_KNOWLEDGE = "search_driving_knowledge";
    public static final String QUERY_PUBLIC_SCHOOLS = "query_public_schools";
    public static final String QUERY_PUBLIC_COACHES_AND_REVIEWS = "query_public_coaches_and_reviews";
    public static final String GET_MY_STUDENT_PROFILE = "get_my_student_profile";
    public static final String GET_MY_WRONG_BOOK = "get_my_wrong_book";
    public static final String GET_MY_MOCK_EXAM_STATS = "get_my_mock_exam_stats";
    public static final String GET_MY_LEARNING_PROGRESS = "get_my_learning_progress";
    public static final String GET_MY_QUESTION_ACTIONS = "get_my_question_actions";
    public static final String GET_COACH_TEACHING_OVERVIEW = "get_coach_teaching_overview";
    public static final String GET_COACH_SCHEDULE_AND_STUDENTS = "get_coach_schedule_and_students";
    public static final String GET_SCHOOL_OPERATIONS_OVERVIEW = "get_school_operations_overview";
    public static final String GET_SCHOOL_COACH_QUALITY = "get_school_coach_quality";
    public static final String GET_ADMIN_PLATFORM_METRICS = "get_admin_platform_metrics";

    public static final String LABEL_SEARCH_DRIVING_KNOWLEDGE = "题库法规知识";
    public static final String LABEL_QUERY_PUBLIC_SCHOOLS = "公开驾校信息";
    public static final String LABEL_QUERY_PUBLIC_COACHES_AND_REVIEWS = "公开教练与学员评价";
    public static final String LABEL_GET_MY_STUDENT_PROFILE = "个人学车档案";
    public static final String LABEL_GET_MY_WRONG_BOOK = "个人错题本";
    public static final String LABEL_GET_MY_MOCK_EXAM_STATS = "模拟考试记录";
    public static final String LABEL_GET_MY_LEARNING_PROGRESS = "预约与报考进度";
    public static final String LABEL_GET_MY_QUESTION_ACTIONS = "收藏与标记题目";
    public static final String LABEL_GET_COACH_TEACHING_OVERVIEW = "带教学员与教学概况";
    public static final String LABEL_GET_COACH_SCHEDULE_AND_STUDENTS = "教练预约排期与学员明细";
    public static final String LABEL_GET_SCHOOL_OPERATIONS_OVERVIEW = "本校经营与学员数据";
    public static final String LABEL_GET_SCHOOL_COACH_QUALITY = "本校教练口碑与负荷";
    public static final String LABEL_GET_ADMIN_PLATFORM_METRICS = "平台脱敏运营统计";

    private static final Set<String> ALL_PUBLIC_ROLES = Set.of(
            ROLE_GUEST, Roles.STUDENT, Roles.COACH, Roles.SCHOOL, Roles.ADMIN);

    private final List<HomeChatToolDefinition> definitions;
    private final Map<String, HomeChatToolDefinition> byName;

    public HomeChatToolCatalog() {
        List<HomeChatToolDefinition> list = List.of(
                new HomeChatToolDefinition(
                        SEARCH_DRIVING_KNOWLEDGE,
                        ALL_PUBLIC_ROLES,
                        LABEL_SEARCH_DRIVING_KNOWLEDGE,
                        "正在检索驾考题库与交规资料…",
                        "检索驾考科目一、科目四题库解析、交通标志、扣分罚款与法规知识证据。",
                        """
                        {"type":"object","properties":{"query":{"type":"string","maxLength":120,"description":"检索关键词或交规问题"},"subject":{"type":"integer","enum":[1,4],"description":"可选，1表示科目一，4表示科目四"}},"required":["query"],"additionalProperties":false}
                        """),
                new HomeChatToolDefinition(
                        QUERY_PUBLIC_SCHOOLS,
                        ALL_PUBLIC_ROLES,
                        LABEL_QUERY_PUBLIC_SCHOOLS,
                        "正在查询公开驾校与评分榜单…",
                        "查询平台在营驾校的公开信息，包括城市、地址、工作时间、C1/C2 价格、评分、评价数与教练团队概览。",
                        """
                        {"type":"object","properties":{"city":{"type":"string","maxLength":30,"description":"可选，按城市筛选如武汉"},"keyword":{"type":"string","maxLength":40,"description":"可选，按驾校名称关键词筛选"},"sortBy":{"type":"string","enum":["rating","price_c1","price_c2"],"description":"可选排序：rating评分优先、price_c1或price_c2价格低优先"},"limit":{"type":"integer","minimum":1,"maximum":10,"description":"返回条数，默认5，最多10"}},"additionalProperties":false}
                        """),
                new HomeChatToolDefinition(
                        QUERY_PUBLIC_COACHES_AND_REVIEWS,
                        ALL_PUBLIC_ROLES,
                        LABEL_QUERY_PUBLIC_COACHES_AND_REVIEWS,
                        "正在查询公开教练评分与近期评价…",
                        "查询平台公开的教练评分榜、脱敏后的近期学员真实评价与评价趋势统计，可按驾校名或教练名筛选；询问评价趋势或评价趋势图时请将 includeTrend 设为 true。",
                        """
                        {"type":"object","properties":{"schoolName":{"type":"string","maxLength":40,"description":"可选，驾校名称关键词"},"coachName":{"type":"string","maxLength":30,"description":"可选，教练姓名关键词"},"days":{"type":"integer","minimum":7,"maximum":365,"description":"可选，评价趋势统计最近天数，默认90（近3个月传90）"},"includeTrend":{"type":"boolean","description":"可选，当用户询问评价趋势、口碑走势或评价趋势图时设为true，自动在对话气泡内渲染可视化评价趋势图"},"limit":{"type":"integer","minimum":1,"maximum":10,"description":"返回条数，默认5，最多10"}},"additionalProperties":false}
                        """),
                new HomeChatToolDefinition(
                        GET_MY_STUDENT_PROFILE,
                        Set.of(Roles.STUDENT),
                        LABEL_GET_MY_STUDENT_PROFILE,
                        "正在读取你的学车档案与绑定信息…",
                        "读取当前登录学员本人的学车档案，包括学习阶段、报名状态、所属驾校与绑定教练。",
                        """
                        {"type":"object","properties":{},"additionalProperties":false}
                        """),
                new HomeChatToolDefinition(
                        GET_MY_WRONG_BOOK,
                        Set.of(Roles.STUDENT),
                        LABEL_GET_MY_WRONG_BOOK,
                        "正在查询你的错题本记录…",
                        "查询当前登录学员本人的错题总数、顽固错题、薄弱章节及高频错题题干与解析摘要（仅限科目一、科目四理论题库错题；科目二、科目三实操练车问题切勿调用本工具）。",
                        """
                        {"type":"object","properties":{"subject":{"type":"integer","enum":[1,4],"description":"可选，1表示科目一，4表示科目四"},"chapter":{"type":"string","maxLength":40,"description":"可选，按章节名称关键词筛选"},"onlyStubborn":{"type":"boolean","description":"可选，为true时仅返回错2次及以上的顽固错题"},"limit":{"type":"integer","minimum":1,"maximum":10,"description":"返回明细条数，默认6，最多10"}},"additionalProperties":false}
                        """),
                new HomeChatToolDefinition(
                        GET_MY_MOCK_EXAM_STATS,
                        Set.of(Roles.STUDENT),
                        LABEL_GET_MY_MOCK_EXAM_STATS,
                        "正在查询你的模拟考试成绩与趋势…",
                        "查询当前登录学员本人的科目一或科目四模拟考试场次、均分、最新分、最高/最低分、通过率、近期连续及格次数、分数趋势与薄弱章节。",
                        """
                        {"type":"object","properties":{"subject":{"type":"integer","enum":[1,4],"description":"可选，1表示科目一，4表示科目四"},"days":{"type":"integer","minimum":7,"maximum":365,"description":"统计最近天数，默认90"}},"additionalProperties":false}
                        """),
                new HomeChatToolDefinition(
                        GET_MY_LEARNING_PROGRESS,
                        Set.of(Roles.STUDENT),
                        LABEL_GET_MY_LEARNING_PROGRESS,
                        "正在查询你的练车预约、培训与报考进度…",
                        "查询当前登录学员本人的练车预约安排、近期科目二/科目三实操培训打卡学时与评语以及科一至科四真实考试报名与通过/未通过成绩记录。",
                        """
                        {"type":"object","properties":{"subject":{"type":"integer","enum":[1,2,3,4],"description":"可选，按科目1/2/3/4筛选"},"includeHistory":{"type":"boolean","description":"可选，是否包含历史预约与培训记录"}},"additionalProperties":false}
                        """),
                new HomeChatToolDefinition(
                        GET_MY_QUESTION_ACTIONS,
                        Set.of(Roles.STUDENT),
                        LABEL_GET_MY_QUESTION_ACTIONS,
                        "正在查询你收藏和标记的题目…",
                        "查询当前登录学员本人收藏或标记的题目统计、章节分布及题干摘要。",
                        """
                        {"type":"object","properties":{"subject":{"type":"integer","enum":[1,4],"description":"可选，1表示科目一，4表示科目四"},"type":{"type":"string","enum":["all","favorite","marked"],"description":"筛选类型：all全部、favorite收藏、marked标记"},"limit":{"type":"integer","minimum":1,"maximum":10,"description":"返回题干条数，默认6，最多10"}},"additionalProperties":false}
                        """),
                new HomeChatToolDefinition(
                        GET_COACH_TEACHING_OVERVIEW,
                        Set.of(Roles.COACH),
                        LABEL_GET_COACH_TEACHING_OVERVIEW,
                        "正在查询你负责学员的训练与教学统计…",
                        "查询当前登录教练名下且同校学员的整体教学统计、风险分布、理论薄弱章节与备考准备度。",
                        """
                        {"type":"object","properties":{"days":{"type":"integer","minimum":7,"maximum":365,"description":"统计最近天数，默认30"},"focus":{"type":"string","enum":["overview","risk","readiness","theory"],"description":"关注维度：overview综合、risk风险、readiness报考准备度、theory理论表现"}},"additionalProperties":false}
                        """),
                new HomeChatToolDefinition(
                        GET_COACH_SCHEDULE_AND_STUDENTS,
                        Set.of(Roles.COACH),
                        LABEL_GET_COACH_SCHEDULE_AND_STUDENTS,
                        "正在查询近期练车预约与重点学员状态…",
                        "查询当前登录教练近期练车预约排期及名下学员（含重点跟进/风险学员）的脱敏学习状态。",
                        """
                        {"type":"object","properties":{"keyword":{"type":"string","maxLength":30,"description":"可选，按名下学员昵称筛选"},"onlyRisk":{"type":"boolean","description":"可选，为true时仅返回需要重点关注的风险学员"},"days":{"type":"integer","minimum":1,"maximum":30,"description":"查看预约天数范围，默认14"}},"additionalProperties":false}
                        """),
                new HomeChatToolDefinition(
                        GET_SCHOOL_OPERATIONS_OVERVIEW,
                        Set.of(Roles.SCHOOL),
                        LABEL_GET_SCHOOL_OPERATIONS_OVERVIEW,
                        "正在查询本驾校的招生、培训与通过率数据…",
                        "查询当前登录驾校本机构的招生转化漏斗、学员理论模拟通过率、在训学员进度与教练负荷概览。",
                        """
                        {"type":"object","properties":{"days":{"type":"integer","minimum":7,"maximum":365,"description":"统计最近天数，默认30"},"focus":{"type":"string","enum":["overview","funnel","theory","load"],"description":"关注维度：overview综合、funnel招生漏斗、theory理论通过率、load教练负荷"}},"additionalProperties":false}
                        """),
                new HomeChatToolDefinition(
                        GET_SCHOOL_COACH_QUALITY,
                        Set.of(Roles.SCHOOL),
                        LABEL_GET_SCHOOL_COACH_QUALITY,
                        "正在查询本校教练的评分、评价与带教负荷…",
                        "查询本驾校教练的学员评价星级、在训学员量、近期带教签到、学员复考预警、脱敏差评摘要与本校评价趋势（设 includeTrend=true 自动渲染本校评价趋势图）。",
                        """
                        {"type":"object","properties":{"coachName":{"type":"string","maxLength":30,"description":"可选，按本校教练姓名筛选"},"onlyAlert":{"type":"boolean","description":"可选，为true时仅返回存在预警项的教练"},"days":{"type":"integer","minimum":7,"maximum":365,"description":"统计最近天数，默认30"},"includeTrend":{"type":"boolean","description":"可选，询问本校评价趋势或评价趋势图时设为true，自动渲染本校评价趋势图"}},"additionalProperties":false}
                        """),
                new HomeChatToolDefinition(
                        GET_ADMIN_PLATFORM_METRICS,
                        Set.of(Roles.ADMIN),
                        LABEL_GET_ADMIN_PLATFORM_METRICS,
                        "正在查询平台脱敏运营与治理统计…",
                        "查询全平台脱敏后的驾校、教练、学员规模、招生转化、入驻趋势、学员评价趋势（focus=reviews 自动渲染评价趋势图）、数据质量与 AI 治理聚合统计。",
                        """
                        {"type":"object","properties":{"days":{"type":"integer","minimum":7,"maximum":365,"description":"统计最近天数，默认30（评价趋势建议90）"},"focus":{"type":"string","enum":["overview","onboarding","enrollment","data_quality","ai_governance","reviews"],"description":"关注维度：overview平台总览、onboarding入驻趋势、enrollment招生转化、data_quality数据质量、ai_governance AI治理、reviews全平台学员评价趋势与星级分布（自动附带评价趋势图）"}},"additionalProperties":false}
                        """)
        );
        this.definitions = List.copyOf(list);
        Map<String, HomeChatToolDefinition> map = new LinkedHashMap<>();
        for (HomeChatToolDefinition def : list) {
            map.put(def.name(), def);
        }
        this.byName = Map.copyOf(map);
    }

    public List<HomeChatToolDefinition> all() {
        return definitions;
    }

    public Optional<HomeChatToolDefinition> find(String name) {
        if (name == null || name.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(byName.get(name.trim()));
    }

    public List<HomeChatToolDefinition> allowedFor(SecurityUser user) {
        String roleCode = resolveRoleCode(user);
        if (ROLE_UNKNOWN.equals(roleCode)) {
            return List.of();
        }
        return definitions.stream()
                .filter(def -> def.isAllowedForRole(roleCode))
                .toList();
    }

    public static String resolveRoleCode(SecurityUser user) {
        if (user == null) {
            return ROLE_GUEST;
        }
        if (!user.isEnabled() || user.getId() == null) {
            return ROLE_UNKNOWN;
        }
        String role = user.getRoleCode() == null ? "" : user.getRoleCode().trim().toUpperCase(Locale.ROOT);
        return switch (role) {
            case Roles.STUDENT, Roles.COACH, Roles.SCHOOL, Roles.ADMIN -> role;
            default -> ROLE_UNKNOWN;
        };
    }
}
