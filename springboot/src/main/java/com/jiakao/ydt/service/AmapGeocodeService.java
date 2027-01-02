package com.jiakao.ydt.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.config.IntegrationProperties;
import com.jiakao.ydt.config.RedisCacheConfig;
import com.jiakao.ydt.dto.GeoPointDto;
import com.jiakao.ydt.util.AmapSigUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

/**
 * 高德地图地理编码（REST），Key 仅在后端使用。
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class AmapGeocodeService {

    private static final String GEOCODE_URL = "https://restapi.amap.com/v3/geocode/geo";
    private static final int AMAP_TIMEOUT_MILLIS = 10_000;
    static final String CACHE_UNLESS_EXPRESSION = "#result == null";

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final HttpClient HTTP_CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofMillis(AMAP_TIMEOUT_MILLIS))
            .build();

    private final IntegrationProperties integrationProperties;

    @Cacheable(cacheNames = RedisCacheConfig.AMAP_GEOCODE, key = "#address == null ? '' : #address.trim()", unless = CACHE_UNLESS_EXPRESSION)
    public GeoPointDto geocode(String address) {
        if (address == null || address.isBlank()) {
            return null;
        }
        String key = integrationProperties.getAmapKey();
        if (key == null || key.isBlank()) {
            return null;
        }
        Map<String, Object> param = new HashMap<>();
        param.put("key", key);
        param.put("address", address.trim());
        AmapSigUtil.appendSig(param, integrationProperties.getAmapSecret());
        try {
            String url = AmapDirectionService.buildUrlWithQuery(GEOCODE_URL, param);
            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofMillis(AMAP_TIMEOUT_MILLIS))
                    .GET()
                    .build();
            HttpResponse<String> resp = HTTP_CLIENT.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            return parseGeocodeResponse(resp.body());
        } catch (Exception e) {
            log.warn("高德地理编码请求失败，降级为空坐标 errorType={}", e.getClass().getSimpleName());
            return null;
        }
    }

    static GeoPointDto parseGeocodeResponse(String body) throws Exception {
        if (body == null || body.isBlank()) {
            return null;
        }
        JsonNode root = OBJECT_MAPPER.readTree(body);
        if (!"1".equals(root.path("status").asText(null))) {
            return null;
        }
        JsonNode geocodes = root.path("geocodes");
        if (!geocodes.isArray() || geocodes.isEmpty()) {
            return null;
        }
        JsonNode first = geocodes.get(0);
        String loc = first.path("location").asText(null);
        if (loc == null || !loc.contains(",")) {
            return null;
        }
        String[] parts = loc.split(",");
        BigDecimal lng = new BigDecimal(parts[0].trim());
        BigDecimal lat = new BigDecimal(parts[1].trim());
        JsonNode formattedNode = first.get("formatted_address");
        String formattedAddress = (formattedNode == null || formattedNode.isNull())
                ? null : formattedNode.asText(null);
        return new GeoPointDto(lng, lat, loc, formattedAddress);
    }
}
