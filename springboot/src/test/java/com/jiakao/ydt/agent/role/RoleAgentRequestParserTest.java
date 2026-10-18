package com.jiakao.ydt.agent.role;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisRequest;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.security.RoleAgentRequestParser;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RoleAgentRequestParserTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private RoleAgentRequestParser parser;

    @BeforeEach
    void setUp() {
        parser = new RoleAgentRequestParser();
    }

    @Test
    void acceptsOnlyTheThreePublicRequestFields() throws Exception {
        JsonNode request = objectMapper.readTree("{\"analysisType\":\"TEACHING_PLAN\",\"periodDays\":14,\"focus\":\"近期教学安排\"}");

        assertThat(parser.parse(request))
                .isEqualTo(new RoleAgentAnalysisRequest("TEACHING_PLAN", 14, "近期教学安排"));
    }

    @Test
    void rejectsNullAndNonObjectPayloads() throws Exception {
        assertThatThrownBy(() -> parser.parse(null))
                .hasMessageContaining("对象");
        assertThatThrownBy(() -> parser.parse(objectMapper.readTree("[]")))
                .hasMessageContaining("对象");
        assertThatThrownBy(() -> parser.parse(objectMapper.readTree("null")))
                .hasMessageContaining("对象");
    }

    @Test
    void rejectsMissingOrBlankAnalysisType() throws Exception {
        JsonNode missing = objectMapper.readTree("{\"periodDays\":14}");
        JsonNode blank = objectMapper.readTree("{\"analysisType\":\"  \",\"periodDays\":14}");

        assertThatThrownBy(() -> parser.parse(missing))
                .hasMessageContaining("analysisType");
        assertThatThrownBy(() -> parser.parse(blank))
                .hasMessageContaining("analysisType");
    }

    @Test
    void rejectsUnknownAndCanonicalizedIdentityProperties() throws Exception {
        assertThatThrownBy(() -> parser.parse(objectMapper.readTree("{\"analysisType\":\"TEACHING_PLAN\",\"periodDays\":14,\"extra\":true}")))
                .hasMessageContaining("不支持的字段");

        String[] identityProperties = {"student_id", "school-id", "targetUserId", "studentIds", "schoolIds", "ids"};
        for (String property : identityProperties) {
            String json = "{\"analysisType\":\"TEACHING_PLAN\",\"periodDays\":14,\"" + property + "\":9}";
            assertThatThrownBy(() -> parser.parse(objectMapper.readTree(json)))
                    .hasMessageContaining("不允许指定人员或组织范围");
        }
    }

    @Test
    void rejectsClientRetryControlsInsteadOfAllowingThemToReachServerOwnedPlanning() throws Exception {
        for (String retryValue : new String[]{"true", "false"}) {
            String json = "{\"analysisType\":\"TEACHING_PLAN\",\"periodDays\":14,\"retry\":"
                    + retryValue + "}";
            assertThatThrownBy(() -> parser.parse(objectMapper.readTree(json)))
                    .hasMessageContaining("重试");
        }
    }

    @Test
    void rejectsInvalidPeriodValuesAndNonIntegerValues() throws Exception {
        for (int period : new int[]{0, 366, -1}) {
            String json = "{\"analysisType\":\"TEACHING_PLAN\",\"periodDays\":" + period + "}";
            assertThatThrownBy(() -> parser.parse(objectMapper.readTree(json)))
                    .hasMessageContaining("1 到 365");
        }
        for (String nonInteger : new String[]{"\"14\"", "14.5", "[]", "{}", "true"}) {
            String json = "{\"analysisType\":\"TEACHING_PLAN\",\"periodDays\":" + nonInteger + "}";
            assertThatThrownBy(() -> parser.parse(objectMapper.readTree(json)))
                    .as("periodDays=%s", nonInteger)
                    .hasMessageContaining("periodDays 必须是整数");
        }
    }

    /**
     * 2026-09-18：{@code periodDays} 从"必填"改成"可选"。缺失或 JSON null 时由服务端按分析类型取
     * 目录缺省（9 个分析全部是 365 = 全部历史）——这正是用户要求的"分析周期默认 365 天"，也是
     * 演示库数据偏旧时唯一能产出真实报告的窗口。显式给出的合法值仍然原样透传。
     */
    @Test
    void defaultsThePeriodToTheAnalysisTypeCatalogValueWhenTheClientOmitsIt() throws Exception {
        for (RoleAgentAnalysisType type : RoleAgentAnalysisType.values()) {
            assertThat(type.defaultPeriodDays())
                    .as("%s 的目录缺省", type.name())
                    .isEqualTo(365);

            assertThat(parser.parse(objectMapper.readTree(
                    "{\"analysisType\":\"" + type.name() + "\"}")))
                    .as("%s：字段缺失", type.name())
                    .isEqualTo(new RoleAgentAnalysisRequest(type.name(), 365, null));
            assertThat(parser.parse(objectMapper.readTree(
                    "{\"analysisType\":\"" + type.name() + "\",\"periodDays\":null}")))
                    .as("%s：JSON null", type.name())
                    .isEqualTo(new RoleAgentAnalysisRequest(type.name(), 365, null));
        }

        // 显式合法值照旧透传，缺省绝不覆盖用户的选择。
        assertThat(parser.parse(objectMapper.readTree(
                "{\"analysisType\":\"TEACHING_PLAN\",\"periodDays\":14}")))
                .isEqualTo(new RoleAgentAnalysisRequest("TEACHING_PLAN", 14, null));
    }

    /**
     * 未知分析类型的周期不做判定：解析器留 {@code null}，由角色目录给出权威拒绝，
     * 免得把"这个角色没有这个分析任务"伪装成"周期不合法"。
     */
    @Test
    void leavesThePeriodUnresolvedForUnknownAnalysisTypes() throws Exception {
        assertThat(parser.parse(objectMapper.readTree("{\"analysisType\":\"NOT_A_ROLE_ANALYSIS\"}")))
                .isEqualTo(new RoleAgentAnalysisRequest("NOT_A_ROLE_ANALYSIS", null, null));
    }

    @Test
    void rejectsFocusLongerThanTwoHundredUnicodeCodePoints() throws Exception {
        String focus = "😀".repeat(201);
        String json = objectMapper.createObjectNode()
                .put("analysisType", "TEACHING_PLAN")
                .put("periodDays", 14)
                .put("focus", focus)
                .toString();

        assertThatThrownBy(() -> parser.parse(objectMapper.readTree(json)))
                .hasMessageContaining("200");
    }

    @Test
    void rejectsSensitiveFocusAndRedactsSensitiveModelText() {
        String[] sensitiveValues = {
                "联系 13800138000",
                "身份证 11010519491231002X",
                "JWT eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxIn0.signature",
                "password=secret-value",
                "apiKey=secret-value",
                "sk-test-secret",
                "jdbc:mysql://db.internal/app",
                "Authorization: Bearer eyJhbGciOiJIUzI1NiJ9.payload.signature"
        };

        for (String sensitive : sensitiveValues) {
            assertThatThrownBy(() -> RoleAgentSensitiveDataPolicy.rejectFocus(sensitive))
                    .hasMessageContaining("敏感");
            String redacted = RoleAgentSensitiveDataPolicy.redactModelText("建议内容: " + sensitive);
            assertThat(redacted).doesNotContain(sensitive);
            assertThat(redacted).contains("[已隐藏]");
        }
    }

    @Test
    void rejectsAndRedactsCredentialMarkersWithUnicodePrefixesAndWithoutValues() {
        String[] sensitiveValues = {
                "前缀password=secret",
                "前缀apiKey=secret",
                "前缀sk-secret",
                "password=",
                "apiKey=",
                "sk-"
        };

        for (String sensitive : sensitiveValues) {
            assertThatThrownBy(() -> RoleAgentSensitiveDataPolicy.rejectFocus(sensitive))
                    .satisfies(error -> {
                        assertThat(error).hasMessageContaining("敏感");
                        assertThat(error).hasMessageNotContaining(sensitive);
                    });
            assertThat(RoleAgentSensitiveDataPolicy.redactModelText("内容 " + sensitive))
                    .doesNotContain(sensitive)
                    .contains("[已隐藏]");
        }
        String multiple = "password=first,apiKey=second,sk-third";
        String multipleRedacted = RoleAgentSensitiveDataPolicy.redactModelText(multiple);
        assertThat(multipleRedacted)
                .doesNotContain("password=first")
                .doesNotContain("apiKey=second")
                .doesNotContain("sk-third")
                .contains("[已隐藏]");
        assertThat(multipleRedacted.split("\\[已隐藏]", -1)).hasSize(4);
        assertThat(RoleAgentSensitiveDataPolicy.redactModelText(null)).isEmpty();
    }
}
