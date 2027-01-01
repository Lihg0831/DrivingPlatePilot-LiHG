package com.jiakao.ydt.rag.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * Vector store provider selection settings (qdrant | milvus).
 */
@Getter
@Setter
@Configuration
@ConfigurationProperties(prefix = "rag.vector-store")
public class RagVectorStoreProperties {

    private String provider = "qdrant";
}
