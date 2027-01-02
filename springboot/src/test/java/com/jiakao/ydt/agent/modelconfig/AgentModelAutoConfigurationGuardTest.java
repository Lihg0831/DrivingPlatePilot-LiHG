package com.jiakao.ydt.agent.modelconfig;

import com.jiakao.ydt.YdtApplication;
import com.jiakao.ydt.agent.graph.config.AgentGraphModelConfiguration;
import com.jiakao.ydt.agent.graph.runtime.TracedChatModel;
import com.jiakao.ydt.ai.AiRoleContextService;
import com.jiakao.ydt.mapper.BizMockExamMapper;
import com.jiakao.ydt.mapper.BizWrongBookMapper;
import com.jiakao.ydt.mapper.RoleAgentFactMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.rag.service.RagSearchService;
import com.jiakao.ydt.service.QuestionQueryService;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.ApplicationContext;

import javax.sql.DataSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * T1-5 startup guard (SPEC-01 §12.2 / §18.1):
 * Boots full {@link YdtApplication} context offline without OpenAI/DashScope keys or MySQL,
 * verifying that {@code spring-ai-openai} core library brings zero auto-configured
 * {@link OpenAiChatModel} beans while preserving {@code dashScopeChatModel} and
 * {@code agentGraphChatModel}.
 */
@SpringBootTest(
        classes = YdtApplication.class,
        properties = {
                "spring.flyway.enabled=false",
                "jwt.secret=test-only-jwt-secret-key-minimum-32-bytes-0123456789",
                "spring.ai.dashscope.api-key=test-only-dashscope-key"
        }
)
class AgentModelAutoConfigurationGuardTest {

    @Autowired
    private ApplicationContext applicationContext;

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
    void contextBootsWithoutOpenAiKeyHasNoAutoConfiguredOpenAiBeanAndPreservesDashScopeGraphEntryPoint() {
        assertThat(applicationContext.getBeansOfType(OpenAiChatModel.class))
                .as("引入 spring-ai-openai 核心库绝不能自动注册 OpenAiChatModel Bean")
                .isEmpty();

        assertThatThrownBy(() -> Class.forName(
                "org.springframework.ai.model.openai.autoconfigure.OpenAiChatAutoConfiguration"))
                .isInstanceOf(ClassNotFoundException.class);
        assertThatThrownBy(() -> Class.forName(
                "org.springframework.ai.autoconfigure.openai.OpenAiAutoConfiguration"))
                .isInstanceOf(ClassNotFoundException.class);

        assertThat(applicationContext.containsBean("dashScopeChatModel")).isTrue();
        ChatModel primary = applicationContext.getBean(ChatModel.class);
        assertThat(primary).isInstanceOf(TracedChatModel.class);
        assertThat(primary).isSameAs(applicationContext.getBean(
                AgentGraphModelConfiguration.AGENT_GRAPH_CHAT_MODEL_BEAN, ChatModel.class));

        TracedChatModel traced = (TracedChatModel) primary;
        assertThat(traced.getDelegate()).isSameAs(applicationContext.getBean("dashScopeChatModel"));
        assertThat(traced.getModelName()).isEqualTo(AgentGraphModelConfiguration.AGENT_GRAPH_MODEL);

        assertThat(applicationContext.getBean(AgentRawChatModelFactory.class))
                .isInstanceOf(DefaultAgentChatModelFactory.class);
        assertThat(applicationContext.getBean(AgentModelClientCache.class)).isNotNull();
    }
}
