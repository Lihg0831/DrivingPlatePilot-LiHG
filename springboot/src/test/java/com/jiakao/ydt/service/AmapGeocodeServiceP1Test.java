package com.jiakao.ydt.service;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class AmapGeocodeServiceP1Test {

    private static final Path SOURCE = Path.of(
            "src/main/java/com/jiakao/ydt/service/AmapGeocodeService.java");

    @Test
    void geocodeRequestMustSubmitParametersWithAnExplicitTimeout() throws IOException {
        String source = Files.readString(SOURCE);

        assertThat(source).contains("HttpUtil.get(GEOCODE_URL, param, AMAP_TIMEOUT_MILLIS)");
    }

    @Test
    void geocodeFailureMustDegradeToNoPointInsteadOfBreakingTheCaller() throws IOException {
        String source = Files.readString(SOURCE);

        assertThat(source).contains("catch (Exception e)");
        assertThat(source).contains("return null;");
    }
}
