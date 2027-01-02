package com.jiakao.ydt.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.YdtApplication;
import com.jiakao.ydt.ai.AiRoleContextService;
import com.jiakao.ydt.mapper.BizMockExamMapper;
import com.jiakao.ydt.mapper.BizWrongBookMapper;
import com.jiakao.ydt.mapper.RoleAgentFactMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.rag.service.RagSearchService;
import com.jiakao.ydt.service.QuestionQueryService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;

import javax.sql.DataSource;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Date;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * SPEC-02B FR-2B-07 / AC-2B-07:
 * Verifies unified Jackson date-format (yyyy-MM-dd HH:mm:ss) and Asia/Shanghai timezone
 * for both java.util.Date and java.time.LocalDateTime.
 */
@SpringBootTest(
        classes = YdtApplication.class,
        properties = {
                "spring.flyway.enabled=false",
                "jwt.secret=test-only-jwt-secret-key-minimum-32-bytes-0123456789",
                "spring.ai.dashscope.api-key=test-only-dashscope-key"
        }
)
class JacksonDateFormatContractTest {

    @Autowired
    private ObjectMapper objectMapper;

    @Value("${spring.jackson.date-format}")
    private String dateFormat;

    @Value("${spring.jackson.time-zone}")
    private String timeZone;

    @MockBean
    private DataSource dataSource;

    @MockBean
    private RoleAgentFactMapper roleAgentFactMapper;

    @MockBean
    private BizMockExamMapper bizMockExamMapper;

    @MockBean
    private BizWrongBookMapper bizWrongBookMapper;

    @MockBean
    private QuestionQueryService questionQueryService;

    @MockBean
    private RagSearchService ragSearchService;

    @MockBean
    private AiRoleContextService aiRoleContextService;

    @MockBean
    private SysCoachMapper sysCoachMapper;

    @MockBean
    private SysSchoolMapper sysSchoolMapper;

    @Test
    void applicationConfigAndObjectMapperEnforceUnifiedShanghaiDateTimeFormat() throws Exception {
        assertThat(dateFormat).isEqualTo("yyyy-MM-dd HH:mm:ss");
        assertThat(timeZone).isEqualTo("Asia/Shanghai");

        // 2026-12-07T00:05:09Z == 2026-12-07 08:05:09 Asia/Shanghai
        Date date = Date.from(Instant.parse("2026-12-07T00:05:09Z"));
        LocalDateTime localDateTime = LocalDateTime.of(2026, 12, 7, 8, 5, 9);

        SamplePayload payload = new SamplePayload(date, localDateTime);
        String json = objectMapper.writeValueAsString(payload);

        assertThat(json).contains("\"legacyDate\":\"2026-12-07 08:05:09\"");
        assertThat(json).contains("\"localDateTime\":\"2026-12-07 08:05:09\"");

        // Deserialization accepts both canonical space format and ISO-8601 T format for backwards compatibility
        SamplePayload fromSpace = objectMapper.readValue(
                "{\"legacyDate\":\"2026-12-07 08:05:09\",\"localDateTime\":\"2026-12-07 08:05:09\"}",
                SamplePayload.class);
        assertThat(fromSpace.localDateTime()).isEqualTo(localDateTime);

        SamplePayload fromIso = objectMapper.readValue(
                "{\"legacyDate\":\"2026-12-07 08:05:09\",\"localDateTime\":\"2026-12-07T08:05:09\"}",
                SamplePayload.class);
        assertThat(fromIso.localDateTime()).isEqualTo(localDateTime);
    }

    record SamplePayload(Date legacyDate, LocalDateTime localDateTime) {}
}
