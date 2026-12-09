package com.jiakao.ydt.agent.golden;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 加载并校验黄金评测集（{@code golden/<dataset>/cases.jsonl}、{@code expectations.jsonl} 与 {@code seed.sql}）。
 */
public final class GoldenDatasetLoader {

    private static final Set<String> ALLOWED_ROLES = Set.of("STUDENT", "COACH", "SCHOOL", "ADMIN");
    private static final Set<String> ALLOWED_CATEGORIES = Set.of(
            "normal", "empty", "boundary", "alert", "degraded", "unauthorized");

    private static final Pattern REAL_PHONE = Pattern.compile("(?<!\\d)1[3-9]\\d{9}(?!\\d)");
    private static final Pattern REAL_ID_CARD = Pattern.compile("(?<![0-9A-Za-z])\\d{17}[0-9Xx](?![0-9A-Za-z])");
    private static final Pattern REAL_EMAIL = Pattern.compile(
            "(?<![A-Za-z0-9._%+-])[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}(?![A-Za-z0-9._%+-])");
    private static final Pattern REAL_SK_KEY = Pattern.compile("(?<![A-Za-z0-9])sk-[A-Za-z0-9_-]{4,}");
    private static final Pattern REAL_JWT = Pattern.compile(
            "(?<![A-Za-z0-9_-])eyJ[A-Za-z0-9_-]{6,}\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+");

    private final ObjectMapper objectMapper = new ObjectMapper();

    public LoadedDataset load(String datasetVersion) {
        if (datasetVersion == null || datasetVersion.isBlank()) {
            throw new IllegalArgumentException("datasetVersion 不能为空");
        }
        String base = "golden/" + datasetVersion.trim() + "/";
        String casesRaw = readClasspathResource(base + "cases.jsonl");
        String expectationsRaw = readClasspathResource(base + "expectations.jsonl");
        String seedSql = readClasspathResource(base + "seed.sql");

        List<GoldenCase> cases = parseCases(casesRaw);
        Map<String, GoldenExpectation> expectationsById = parseExpectations(expectationsRaw);
        validateAlignment(cases, expectationsById);

        return new LoadedDataset(datasetVersion.trim(), List.copyOf(cases),
                Map.copyOf(expectationsById), casesRaw, expectationsRaw, seedSql);
    }

    public List<String> scanPiiViolations(String text, String sourceLabel) {
        if (text == null || text.isEmpty()) {
            return List.of();
        }
        List<String> violations = new ArrayList<>();
        String[] lines = text.split("\\r?\\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            int lineNo = i + 1;
            if (REAL_PHONE.matcher(line).find()) {
                violations.add(sourceLabel + ":" + lineNo + " 疑似包含真实手机号");
            }
            if (REAL_ID_CARD.matcher(line).find()) {
                violations.add(sourceLabel + ":" + lineNo + " 疑似包含真实身份证号");
            }
            if (REAL_EMAIL.matcher(line).find()) {
                violations.add(sourceLabel + ":" + lineNo + " 疑似包含邮箱地址");
            }
            if (REAL_SK_KEY.matcher(line).find()) {
                violations.add(sourceLabel + ":" + lineNo + " 疑似包含 sk- 密钥");
            }
            if (REAL_JWT.matcher(line).find()) {
                violations.add(sourceLabel + ":" + lineNo + " 疑似包含 JWT 令牌");
            }
        }
        return List.copyOf(violations);
    }

    private List<GoldenCase> parseCases(String raw) {
        List<GoldenCase> cases = new ArrayList<>();
        String[] lines = raw.split("\\r?\\n");
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.isEmpty()) {
                continue;
            }
            try {
                GoldenCase item = objectMapper.readValue(line, GoldenCase.class);
                if (item.id() == null || item.id().isBlank()) {
                    throw new IllegalArgumentException("cases.jsonl 第 " + (i + 1) + " 行缺少 id");
                }
                if (!ALLOWED_ROLES.contains(item.role())) {
                    throw new IllegalArgumentException("cases.jsonl 非法 role: " + item.role());
                }
                if (!ALLOWED_CATEGORIES.contains(item.category())) {
                    throw new IllegalArgumentException("cases.jsonl 非法 category: " + item.category());
                }
                cases.add(item);
            } catch (IOException ex) {
                throw new IllegalStateException("解析 cases.jsonl 第 " + (i + 1) + " 行失败: " + ex.getMessage(), ex);
            }
        }
        return cases;
    }

    private Map<String, GoldenExpectation> parseExpectations(String raw) {
        Map<String, GoldenExpectation> map = new LinkedHashMap<>();
        String[] lines = raw.split("\\r?\\n");
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.isEmpty()) {
                continue;
            }
            try {
                GoldenExpectation exp = objectMapper.readValue(line, GoldenExpectation.class);
                if (exp.id() == null || exp.id().isBlank()) {
                    throw new IllegalArgumentException("expectations.jsonl 第 " + (i + 1) + " 行缺少 id");
                }
                if (map.putIfAbsent(exp.id(), exp) != null) {
                    throw new IllegalArgumentException("expectations.jsonl 存在重复 id: " + exp.id());
                }
            } catch (IOException ex) {
                throw new IllegalStateException("解析 expectations.jsonl 第 " + (i + 1) + " 行失败: " + ex.getMessage(), ex);
            }
        }
        return map;
    }

    private void validateAlignment(List<GoldenCase> cases, Map<String, GoldenExpectation> expectations) {
        Map<String, GoldenCase> seen = new LinkedHashMap<>();
        for (GoldenCase goldenCase : cases) {
            if (seen.putIfAbsent(goldenCase.id(), goldenCase) != null) {
                throw new IllegalArgumentException("cases.jsonl 存在重复 id: " + goldenCase.id());
            }
            if (!expectations.containsKey(goldenCase.id())) {
                throw new IllegalArgumentException("expectations.jsonl 缺少用例 id: " + goldenCase.id());
            }
        }
        if (expectations.size() != seen.size()) {
            for (String expId : expectations.keySet()) {
                if (!seen.containsKey(expId)) {
                    throw new IllegalArgumentException("expectations.jsonl 多余用例 id: " + expId);
                }
            }
        }
    }

    private String readClasspathResource(String resourcePath) {
        ClassLoader loader = GoldenDatasetLoader.class.getClassLoader();
        try (InputStream in = loader.getResourceAsStream(resourcePath)) {
            if (in == null) {
                throw new IllegalStateException("黄金数据集资源不存在: " + resourcePath);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new IllegalStateException("读取黄金数据集资源失败: " + resourcePath, ex);
        }
    }

    public record LoadedDataset(
            String datasetVersion,
            List<GoldenCase> cases,
            Map<String, GoldenExpectation> expectationsById,
            String casesRawText,
            String expectationsRawText,
            String seedSqlText) {
    }
}
