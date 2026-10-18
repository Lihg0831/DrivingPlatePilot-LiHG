package com.jiakao.ydt.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * Connection settings for the optional Milvus vector store.
 */
@Getter
@Setter
@Configuration
@ConfigurationProperties(prefix = "milvus")
public class MilvusProperties {

    private String host = "localhost";
    private int port = 19530;
    private String username = "";
    private String password = "";
    private String database = "default";
    private long timeout = 10000L;
}
