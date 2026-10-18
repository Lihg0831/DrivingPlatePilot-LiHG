package com.jiakao.ydt.service;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class AmapDirectionServiceP1Test {

    private static final Path SOURCE = Path.of(
            "src/main/java/com/jiakao/ydt/service/AmapDirectionService.java");

    @Test
    void drivingRequestMustSubmitTheBuiltParameters() throws IOException {
        String source = Files.readString(SOURCE);

        assertThat(source).contains("HttpUtil.get(DRIVING_URL, param, AMAP_TIMEOUT_MILLIS)");
    }

    @Test
    void walkingFallbackMustSubmitTheBuiltParameters() throws IOException {
        String source = Files.readString(SOURCE);

        assertThat(source).contains("HttpUtil.get(WALKING_URL, param, AMAP_TIMEOUT_MILLIS)");
    }
}
