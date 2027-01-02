package com.jiakao.ydt.service;

import com.jiakao.ydt.dto.GeoPointDto;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class AmapGeocodeServiceP1Test {

    private static final Path SOURCE = Path.of(
            "src/main/java/com/jiakao/ydt/service/AmapGeocodeService.java");

    @Test
    void geocodeRequestMustSubmitParametersWithAnExplicitTimeout() throws IOException {
        String source = Files.readString(SOURCE);

        assertThat(source).contains("buildUrlWithQuery(GEOCODE_URL, param)");
        assertThat(source).contains(".timeout(Duration.ofMillis(AMAP_TIMEOUT_MILLIS))");
        assertThat(source).doesNotContain("cn.hutool");
    }

    @Test
    void geocodeFailureMustDegradeToNoPointInsteadOfBreakingTheCaller() throws IOException {
        String source = Files.readString(SOURCE);

        assertThat(source).contains("catch (Exception e)");
        assertThat(source).contains("return null;");
    }

    @Test
    void parsesValidAndInvalidGeocodeResponsesViaJackson() throws Exception {
        String ok = """
                {"status":"1","geocodes":[{"location":"114.3055,30.5928","formatted_address":"湖北省武汉市"}]}
                """;
        GeoPointDto point = AmapGeocodeService.parseGeocodeResponse(ok);
        assertThat(point).isNotNull();
        assertThat(point.getLongitude()).isEqualByComparingTo(new BigDecimal("114.3055"));
        assertThat(point.getLatitude()).isEqualByComparingTo(new BigDecimal("30.5928"));
        assertThat(point.getFormattedAddress()).isEqualTo("湖北省武汉市");

        assertThat(AmapGeocodeService.parseGeocodeResponse("{\"status\":\"0\",\"geocodes\":[]}")).isNull();
    }
}
