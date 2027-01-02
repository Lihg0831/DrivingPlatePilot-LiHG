package com.jiakao.ydt.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.config.IntegrationProperties;
import com.jiakao.ydt.config.RedisCacheConfig;
import com.jiakao.ydt.dto.RoutePlanningResultDto;
import com.jiakao.ydt.util.AmapSigUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 高德 Web 服务路径规划（驾车 / 步行），用于考场线路展示。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AmapDirectionService {

    private static final String DRIVING_URL = "https://restapi.amap.com/v3/direction/driving";
    private static final String WALKING_URL = "https://restapi.amap.com/v3/direction/walking";
    private static final int AMAP_TIMEOUT_MILLIS = 10_000;
    /** 驾车途经点过多时截断，避免超出平台限制 */
    private static final int MAX_ANCHOR_POINTS = 18;

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final HttpClient HTTP_CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofMillis(AMAP_TIMEOUT_MILLIS))
            .build();

    private final IntegrationProperties integrationProperties;

    @Cacheable(cacheNames = RedisCacheConfig.AMAP_DIRECTION, key = "T(com.jiakao.ydt.service.AmapDirectionService).hashKey(#routePathJson)", unless = "#result == null || #result.planMode == 'ERROR'")
    public RoutePlanningResultDto planFromRoutePathJson(String routePathJson) {
        List<double[]> anchors = parseAnchors(routePathJson);
        if (anchors.size() < 2) {
            return fail("至少需要两个有效的 [lng,lat] 锚点用于路径规划");
        }
        if (anchors.size() > MAX_ANCHOR_POINTS) {
            anchors = resampleAnchors(anchors, MAX_ANCHOR_POINTS);
        }

        String origin = formatLngLat(anchors.get(0));
        String destination = formatLngLat(anchors.get(anchors.size() - 1));
        String waypoints = buildWaypoints(anchors);

        JsonNode driving = requestDriving(origin, destination, waypoints);
        if (driving != null && "1".equals(textOrNull(driving, "status"))) {
            List<List<Double>> path = toDtoPath(extractPolyline(driving));
            if (path.size() >= 2) {
                int[] distDur = extractDistanceDuration(driving);
                return ok(path, "DRIVING", distDur[0], distDur[1], textOrNull(driving, "info"));
            }
        } else if (driving != null) {
            log.debug("驾车路径规划未成功: {}", textOrNull(driving, "info"));
        }

        List<List<Double>> walkPath = toDtoPath(chainWalkingSegments(anchors));
        if (walkPath.size() >= 2) {
            return ok(walkPath, "WALKING_SEGMENT", -1, -1, "步行分段拼接");
        }

        List<List<Double>> straight = toDtoPath(anchors);
        return ok(straight, "ANCHOR_STRAIGHT", -1, -1,
                driving != null ? textOrNull(driving, "info") : "路径规划不可用，已按锚点直连展示");
    }

    private RoutePlanningResultDto ok(List<List<Double>> path, String mode, int distMeters, int durSeconds, String info) {
        Integer dm = distMeters >= 0 ? distMeters : null;
        Integer ds = durSeconds >= 0 ? durSeconds : null;
        return new RoutePlanningResultDto(path, mode, dm, ds, info);
    }

    private RoutePlanningResultDto fail(String msg) {
        return new RoutePlanningResultDto(List.of(), "ERROR", null, null, msg);
    }

    List<double[]> parseAnchors(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            JsonNode arr = OBJECT_MAPPER.readTree(json);
            if (!arr.isArray()) {
                return List.of();
            }
            List<double[]> out = new ArrayList<>();
            for (JsonNode pt : arr) {
                if (pt == null || !pt.isArray() || pt.size() < 2) {
                    continue;
                }
                double lng = pt.get(0).asDouble(Double.NaN);
                double lat = pt.get(1).asDouble(Double.NaN);
                if (Double.isFinite(lng) && Double.isFinite(lat)) {
                    out.add(new double[]{lng, lat});
                }
            }
            return out;
        } catch (Exception e) {
            log.warn("解析 routePathJson 失败: {}", e.getMessage());
            return List.of();
        }
    }

    private List<double[]> resampleAnchors(List<double[]> anchors, int max) {
        if (anchors.size() <= max) {
            return anchors;
        }
        List<double[]> out = new ArrayList<>(max);
        out.add(anchors.get(0));
        double step = (anchors.size() - 1.0) / (max - 1);
        for (int i = 1; i < max - 1; i++) {
            int idx = (int) Math.round(i * step);
            idx = Math.min(idx, anchors.size() - 2);
            out.add(anchors.get(idx));
        }
        out.add(anchors.get(anchors.size() - 1));
        return out;
    }

    private static String formatLngLat(double[] p) {
        return p[0] + "," + p[1];
    }

    private static String buildWaypoints(List<double[]> anchors) {
        if (anchors.size() <= 2) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 1; i < anchors.size() - 1; i++) {
            if (i > 1) {
                sb.append('|');
            }
            sb.append(formatLngLat(anchors.get(i)));
        }
        return sb.toString();
    }

    private JsonNode requestDriving(String origin, String destination, String waypoints) {
        String key = integrationProperties.getAmapKey();
        if (key == null || key.isBlank()) {
            return null;
        }
        Map<String, Object> param = new HashMap<>();
        param.put("key", key);
        param.put("origin", origin);
        param.put("destination", destination);
        param.put("extensions", "all");
        if (waypoints != null && !waypoints.isBlank()) {
            param.put("waypoints", waypoints);
        }
        AmapSigUtil.appendSig(param, integrationProperties.getAmapSecret());
        try {
            // 参数中包含 key、签名、起终点和途经点，必须随请求提交。
            return requestAmapJson(DRIVING_URL, param);
        } catch (Exception e) {
            log.warn("驾车路径请求异常: {}", e.getMessage());
            return null;
        }
    }

    private JsonNode requestWalking(String origin, String destination) {
        String key = integrationProperties.getAmapKey();
        if (key == null || key.isBlank()) {
            return null;
        }
        Map<String, Object> param = new HashMap<>();
        param.put("key", key);
        param.put("origin", origin);
        param.put("destination", destination);
        AmapSigUtil.appendSig(param, integrationProperties.getAmapSecret());
        try {
            // 步行降级同样需要提交签名和坐标参数，否则高德会按空请求处理。
            return requestAmapJson(WALKING_URL, param);
        } catch (Exception e) {
            log.warn("步行路径请求异常: {}", e.getMessage());
            return null;
        }
    }

    private JsonNode requestAmapJson(String baseUrl, Map<String, Object> param) throws Exception {
        String url = buildUrlWithQuery(baseUrl, param);
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofMillis(AMAP_TIMEOUT_MILLIS))
                .GET()
                .build();
        HttpResponse<String> resp = HTTP_CLIENT.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (resp.body() == null || resp.body().isBlank()) {
            return null;
        }
        return OBJECT_MAPPER.readTree(resp.body());
    }

    static String buildUrlWithQuery(String baseUrl, Map<String, Object> param) {
        if (param == null || param.isEmpty()) {
            return baseUrl;
        }
        StringBuilder sb = new StringBuilder(baseUrl);
        boolean first = !baseUrl.contains("?");
        for (Map.Entry<String, Object> entry : param.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null) {
                continue;
            }
            sb.append(first ? '?' : '&');
            first = false;
            sb.append(URLEncoder.encode(entry.getKey(), StandardCharsets.UTF_8));
            sb.append('=');
            sb.append(URLEncoder.encode(entry.getValue().toString(), StandardCharsets.UTF_8));
        }
        return sb.toString();
    }

    List<double[]> extractPolyline(JsonNode root) {
        JsonNode routeObj = root.path("route");
        if (routeObj.isMissingNode() || routeObj.isNull()) {
            return List.of();
        }
        JsonNode paths = routeObj.path("paths");
        if (!paths.isArray() || paths.isEmpty()) {
            return List.of();
        }
        JsonNode path0 = paths.get(0);
        JsonNode steps = path0.path("steps");
        if (!steps.isArray()) {
            return List.of();
        }
        List<double[]> out = new ArrayList<>();
        for (JsonNode step : steps) {
            String poly = textOrNull(step, "polyline");
            if (poly == null || poly.isBlank()) {
                continue;
            }
            for (String seg : poly.split(";")) {
                String[] ll = seg.split(",");
                if (ll.length >= 2) {
                    try {
                        out.add(new double[]{Double.parseDouble(ll[0].trim()), Double.parseDouble(ll[1].trim())});
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
        }
        return dedupeConsecutive(out);
    }

    int[] extractDistanceDuration(JsonNode root) {
        try {
            JsonNode routeObj = root.path("route");
            if (routeObj.isMissingNode() || routeObj.isNull()) {
                return new int[]{-1, -1};
            }
            JsonNode paths = routeObj.path("paths");
            if (!paths.isArray() || paths.isEmpty()) {
                return new int[]{-1, -1};
            }
            JsonNode path0 = paths.get(0);
            int dist = parseIntSafe(path0.get("distance"));
            int dur = parseIntSafe(path0.get("duration"));
            return new int[]{dist, dur};
        } catch (Exception e) {
            return new int[]{-1, -1};
        }
    }

    private static int parseIntSafe(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return -1;
        }
        if (node.isNumber()) {
            return node.asInt();
        }
        String s = node.asText("");
        if (s.isBlank()) {
            return -1;
        }
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static String textOrNull(JsonNode node, String field) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return null;
        }
        JsonNode val = node.get(field);
        return (val == null || val.isNull() || val.isMissingNode()) ? null : val.asText(null);
    }

    private static boolean nearSame(double[] a, double[] b) {
        return Math.abs(a[0] - b[0]) < 1e-5 && Math.abs(a[1] - b[1]) < 1e-5;
    }

    /**
     * 多段锚点：逐段步行规划后拼接。
     */
    private List<double[]> chainWalkingSegments(List<double[]> anchors) {
        List<double[]> merged = new ArrayList<>();
        for (int i = 0; i < anchors.size() - 1; i++) {
            String o = formatLngLat(anchors.get(i));
            String d = formatLngLat(anchors.get(i + 1));
            JsonNode resp = requestWalking(o, d);
            if (resp == null || !"1".equals(textOrNull(resp, "status"))) {
                continue;
            }
            List<double[]> seg = extractPolyline(resp);
            if (seg.isEmpty()) {
                continue;
            }
            if (merged.isEmpty()) {
                merged.addAll(seg);
            } else {
                double[] last = merged.get(merged.size() - 1);
                double[] first = seg.get(0);
                if (nearSame(last, first)) {
                    for (int k = 1; k < seg.size(); k++) {
                        merged.add(seg.get(k));
                    }
                } else {
                    merged.addAll(seg);
                }
            }
        }
        return merged;
    }

    private static List<double[]> dedupeConsecutive(List<double[]> pts) {
        if (pts.isEmpty()) {
            return pts;
        }
        List<double[]> out = new ArrayList<>();
        double[] prev = null;
        for (double[] p : pts) {
            if (prev != null && prev[0] == p[0] && prev[1] == p[1]) {
                continue;
            }
            out.add(p);
            prev = p;
        }
        return out;
    }

    private static List<List<Double>> toDtoPath(List<double[]> pts) {
        List<List<Double>> out = new ArrayList<>();
        for (double[] p : pts) {
            out.add(List.of(p[0], p[1]));
        }
        return out;
    }

    public static String hashKey(String text) {
        if (text == null || text.isBlank()) {
            return "blank";
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            return Integer.toHexString(text.hashCode());
        }
    }
}
