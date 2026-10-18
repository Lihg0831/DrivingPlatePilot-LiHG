package com.jiakao.ydt.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.config.OpenAiProperties;
import com.jiakao.ydt.rag.service.RagContextAssembler;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class OpenAiChatServiceSpringConstructionTest {

    @Test
    void springCanConstructTheChatServiceWithItsInjectedDependencies() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.registerBean(OpenAiProperties.class, OpenAiProperties::new);
            context.registerBean(ObjectMapper.class, () -> new ObjectMapper());
            context.registerBean(RagContextAssembler.class, () -> mock(RagContextAssembler.class));
            context.register(OpenAiChatService.class);

            context.refresh();

            assertThat(context.getBean(OpenAiChatService.class)).isNotNull();
        }
    }
}
