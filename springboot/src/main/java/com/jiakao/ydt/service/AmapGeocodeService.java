package com.jiakao.ydt.service;

import cn.hutool.http.HttpUtil;
import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.jiakao.ydt.config.IntegrationProperties;
import com.jiakao.ydt.config.RedisCacheConfig;
import com.jiakao.ydt.dto.GeoPointDto;
import com.jiakao.ydt.util.AmapSigUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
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
            String body = HttpUtil.get(GEOCODE_URL, param, AMAP_TIMEOUT_MILLIS);
            JSONObject root = JSONUtil.parseObj(body);
            if (!"1".equals(root.getStr("status"))) {
                return null;
            }
            JSONArray geocodes = root.getJSONArray("geocodes");
            if (geocodes == null || geocodes.isEmpty()) {
                return null;
            }
            JSONObject first = geocodes.getJSONObject(0);
            String loc = first.getStr("location");
            if (loc == null || !loc.contains(",")) {
                return null;
            }
            String[] parts = loc.split(",");
            BigDecimal lng = new BigDecimal(parts[0].trim());
            BigDecimal lat = new BigDecimal(parts[1].trim());
            return new GeoPointDto(lng, lat, loc, first.getStr("formatted_address"));
        } catch (Exception e) {
            log.warn("高德地理编码请求失败，降级为空坐标 errorType={}", e.getClass().getSimpleName());
            return null;
        }
    }
}
