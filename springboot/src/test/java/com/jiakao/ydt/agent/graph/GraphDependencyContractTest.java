package com.jiakao.ydt.agent.graph;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class GraphDependencyContractTest {

    @Test
    void pomUsesDashScopeStarterAndKeepsForbiddenMcpArtifactsExcluded() throws Exception {
        String pom = Files.readString(Path.of("pom.xml"));
        assertThat(pom).contains("spring-ai-alibaba-starter-dashscope");
        assertThat(pom).contains("<artifactId>mcp</artifactId>");
        assertThat(pom).contains("<artifactId>mcp-json</artifactId>");
        assertThat(pom).contains("<artifactId>mcp-json-jackson2</artifactId>");
    }
}
