package com.jiakao.ydt.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.config.IntegrationProperties;
import com.jiakao.ydt.dto.RoutePlanningResultDto;
import com.jiakao.ydt.util.AmapSigUtil;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class AmapDirectionServiceP1Test {

    private static final Path SOURCE = Path.of(
            "src/main/java/com/jiakao/ydt/service/AmapDirectionService.java");

    @Test
    void drivingRequestMustSubmitTheBuiltParameters() throws IOException {
        String source = Files.readString(SOURCE);

        assertThat(source).contains("requestAmapJson(DRIVING_URL, param)");
        assertThat(source).contains(".timeout(Duration.ofMillis(AMAP_TIMEOUT_MILLIS))");
        assertThat(source).doesNotContain("cn.hutool");
    }

    @Test
    void walkingFallbackMustSubmitTheBuiltParameters() throws IOException {
        String source = Files.readString(SOURCE);

        assertThat(source).contains("requestAmapJson(WALKING_URL, param)");
        assertThat(source).contains("Duration.ofMillis(AMAP_TIMEOUT_MILLIS)");
    }

    @Test
    void parsesAnchorsExtractsPolylineAndComputesAmapMd5Sig() throws Exception {
        AmapDirectionService service = new AmapDirectionService(new IntegrationProperties());
        List<double[]> anchors = service.parseAnchors("[[114.3055,30.5928],[114.3155,30.6028]]");
        assertThat(anchors).hasSize(2);
        assertThat(anchors.get(0)).containsExactly(114.3055, 30.5928);

        RoutePlanningResultDto noKeyFallback = service.planFromRoutePathJson("[[114.3,30.5],[114.4,30.6]]");
        assertThat(noKeyFallback.getPlanMode()).isEqualTo("ANCHOR_STRAIGHT");
        assertThat(noKeyFallback.getPath()).hasSize(2);

        String sample = """
                {"status":"1","info":"OK","route":{"paths":[{"distance":"1250","duration":"300","steps":[{"polyline":"114.30,30.59;114.30,30.59;114.31,30.60"}]}]}}
                """;
        var root = new ObjectMapper().readTree(sample);
        assertThat(service.extractPolyline(root)).hasSize(2);
        assertThat(service.extractDistanceDuration(root)).containsExactly(1250, 300);

        Map<String, Object> params = new LinkedHashMap<>();
        params.put("key", "k1");
        params.put("address", "武汉");
        AmapSigUtil.appendSig(params, "secret");
        assertThat(params.get("sig")).isEqualTo("39430040a4a9f8f949adfd3a37cdca6d");
    }
}
