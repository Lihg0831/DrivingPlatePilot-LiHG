package com.jiakao.ydt.agent.role.facts;

import com.jiakao.ydt.mapper.RoleAgentFactMapper;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class RoleAgentFactReaderSpringConstructionTest {

    @Test
    void springCanConstructTheFactReaderWithItsMapperDependency() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.registerBean(RoleAgentFactMapper.class, () -> mock(RoleAgentFactMapper.class));
            context.register(RoleAgentFactReader.class);

            context.refresh();

            assertThat(context.getBean(RoleAgentFactReader.class)).isNotNull();
        }
    }
}
