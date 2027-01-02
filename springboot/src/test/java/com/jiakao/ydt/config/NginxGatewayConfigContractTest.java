package com.jiakao.ydt.config;

import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 包 1 模块一 / 模块五 契约测试（AC-S1-01、AC-S1-12）：
 * 纯文件断言校验生产网关 Nginx 配置（1 WS + 5 SSE、禁用缓冲、压缩缓存与安全头）
 * 以及 GitHub Actions CI 三段式流水线门禁配置。
 */
class NginxGatewayConfigContractTest {

    private static final List<String> REQUIRED_SSE_PATHS = List.of(
            "/api/ai/chat/stream",
            "/api/ai/agent-runs/12345/events",
            "/api/alerts/stream",
            "/api/ai/exam-tutor/stream",
            "/api/ai/exam-tutor/public/stream"
    );

    private static final List<String> NON_SSE_PATHS = List.of(
            "/api/ws/chat",
            "/api/schools/public/list",
            "/api/ai/agent-runs/not-a-number/events",
            "/api/ai/chat/stream/extra",
            "/api/alerts/stream/extra"
    );

    private static final List<String> REQUIRED_SECURITY_HEADERS = List.of(
            "add_header X-Content-Type-Options \"nosniff\" always;",
            "add_header X-Frame-Options \"SAMEORIGIN\" always;",
            "add_header Referrer-Policy \"strict-origin-when-cross-origin\" always;",
            "add_header Permissions-Policy \"camera=(), geolocation=()\" always;"
    );

    @Test
    void containerNginxConfCoversWebSocketAllFiveSseCachingGzipAndSecurityHeaders() throws IOException {
        Path nginxConf = resolveRepoRoot().resolve("deploy/nginx.conf");
        assertThat(nginxConf).isRegularFile();

        String content = Files.readString(nginxConf, StandardCharsets.UTF_8);
        assertBalancedBraces(content, "deploy/nginx.conf");
        assertWebSocketBlock(content, "deploy/nginx.conf", "http://backend:8080");
        String sseBlock = assertSseBlock(content, "deploy/nginx.conf", "http://backend:8080");

        // gzip 静态压缩配置
        assertThat(content)
                .contains("gzip on;")
                .contains("gzip_min_length 1024;")
                .contains("gzip_types")
                .contains("text/plain")
                .contains("text/css")
                .contains("application/json")
                .contains("application/javascript")
                .contains("image/svg+xml");

        // 静态资源 /assets/ 长缓存 & index.html 协商缓存
        String assetsBlock = extractLocationBlock(content, "location /assets/");
        assertThat(assetsBlock)
                .as("deploy/nginx.conf 应配置 /assets/ 长缓存")
                .contains("expires 365d;")
                .contains("Cache-Control \"public, immutable\"");

        String indexBlock = extractLocationBlock(content, "location = /index.html");
        assertThat(indexBlock)
                .as("deploy/nginx.conf 应配置 /index.html no-cache")
                .contains("Cache-Control \"no-cache\"");

        // 安全响应头：server 级 + 所有使用 add_header 的子 location 均显式保留（防 Nginx add_header 覆盖丢头）
        for (String header : REQUIRED_SECURITY_HEADERS) {
            assertThat(content).contains(header);
            assertThat(sseBlock).as("SSE block 必须保留安全头: %s", header).contains(header);
            assertThat(assetsBlock).as("/assets/ block 必须保留安全头: %s", header).contains(header);
            assertThat(indexBlock).as("index.html block 必须保留安全头: %s", header).contains(header);
        }
    }

    @Test
    void hostNginxConfCoversWebSocketAndAllFiveSseRoutesWithoutBuffering() throws IOException {
        Path hostNginxConf = resolveRepoRoot().resolve("deploy/host-nginx.conf");
        assertThat(hostNginxConf).isRegularFile();

        String content = Files.readString(hostNginxConf, StandardCharsets.UTF_8);
        assertBalancedBraces(content, "deploy/host-nginx.conf");
        assertWebSocketBlock(content, "deploy/host-nginx.conf", "http://127.0.0.1:8080");
        assertSseBlock(content, "deploy/host-nginx.conf", "http://127.0.0.1:8080");
    }

    @Test
    @SuppressWarnings("unchecked")
    void githubActionsCiWorkflowDefinesAllThreeRequiredGateJobs() throws IOException {
        Path ciWorkflow = resolveRepoRoot().resolve(".github/workflows/ci.yml");
        assertThat(ciWorkflow).isRegularFile();

        String yaml = Files.readString(ciWorkflow, StandardCharsets.UTF_8);

        // 使用 SnakeYAML 校验合法 YAML 结构及 3 个必需 Job
        Object parsed = new Yaml().load(yaml);
        assertThat(parsed).isInstanceOf(Map.class);
        Map<String, Object> root = (Map<String, Object>) parsed;
        Object triggers = root.containsKey("on") ? root.get("on") : root.get(Boolean.TRUE);
        assertThat(triggers).as("ci.yml 必须声明触发器 on").isInstanceOf(Map.class);
        Map<String, Object> triggerMap = (Map<String, Object>) triggers;
        assertThat(triggerMap).containsKeys("push", "pull_request");

        Object jobsObj = root.get("jobs");
        assertThat(jobsObj).as("ci.yml 必须声明 jobs").isInstanceOf(Map.class);
        Map<String, Object> jobs = (Map<String, Object>) jobsObj;
        assertThat(jobs).containsKeys("backend-test", "frontend-test-build", "migration-hygiene");

        // 触发分支与 PR
        assertThat(yaml)
                .contains("main")
                .contains("feat/**")
                .contains("fix/**")
                .contains("refactor/**");

        // Job 1: JDK 17 + Maven Central（严禁依赖本机 .tools/maven-settings.xml）+ JAR V*/R* 校验
        assertThat(yaml)
                .contains("java-version: '17'")
                .contains("mvn -B test")
                .contains("mvn -B package -DskipTests")
                .doesNotContain(".tools/maven-settings.xml")
                .contains("V*.sql")
                .contains("R*.sql");

        // Job 2: Node 22 + npm ci / test / build
        assertThat(yaml)
                .contains("node-version: '22'")
                .contains("npm ci")
                .contains("npm test")
                .contains("npm run build");

        // Job 3: 迁移成对校验 + 两份 nginx 配置校验
        assertThat(yaml)
                .contains("V202612*.sql")
                .contains("deploy/nginx.conf")
                .contains("deploy/host-nginx.conf")
                .contains("proxy_buffering off");
    }

    @Test
    void nginxConfigsConfigureFileUploadStreamingWithoutBufferingAndKeepSecurityHeaders() throws IOException {
        Path containerConf = resolveRepoRoot().resolve("deploy/nginx.conf");
        String containerContent = Files.readString(containerConf, StandardCharsets.UTF_8);
        assertBalancedBraces(containerContent, "deploy/nginx.conf");
        String containerFilesBlock = extractLocationBlock(containerContent, "location /api/files/");
        assertThat(containerFilesBlock)
                .as("deploy/nginx.conf 应配置 /api/files/ 禁请求缓冲与 120s 超时")
                .contains("proxy_pass http://backend:8080;")
                .contains("proxy_http_version 1.1;")
                .contains("proxy_request_buffering off;")
                .contains("proxy_read_timeout 120s;")
                .contains("proxy_send_timeout 120s;");
        for (String header : REQUIRED_SECURITY_HEADERS) {
            assertThat(containerFilesBlock)
                    .as("deploy/nginx.conf /api/files/ block 必须保留安全头: %s", header)
                    .contains(header);
        }

        Path hostConf = resolveRepoRoot().resolve("deploy/host-nginx.conf");
        String hostContent = Files.readString(hostConf, StandardCharsets.UTF_8);
        assertBalancedBraces(hostContent, "deploy/host-nginx.conf");
        String hostFilesBlock = extractLocationBlock(hostContent, "location /api/files/");
        assertThat(hostFilesBlock)
                .as("deploy/host-nginx.conf 应配置 /api/files/ 禁请求缓冲与 120s 超时")
                .contains("proxy_pass http://127.0.0.1:8080;")
                .contains("proxy_http_version 1.1;")
                .contains("proxy_request_buffering off;")
                .contains("proxy_read_timeout 120s;")
                .contains("proxy_send_timeout 120s;");
    }

    @Test
    @SuppressWarnings("unchecked")
    void dockerComposeDefinesOptionalMinioStorageProfileAndUploadsVolume() throws IOException {
        Path composeFile = resolveRepoRoot().resolve("deploy/docker-compose.yml");
        assertThat(composeFile).isRegularFile();

        String rawYaml = Files.readString(composeFile, StandardCharsets.UTF_8);
        Object parsed = new Yaml().load(rawYaml);
        assertThat(parsed).isInstanceOf(Map.class);
        Map<String, Object> root = (Map<String, Object>) parsed;

        Map<String, Object> services = (Map<String, Object>) root.get("services");
        assertThat(services).containsKeys("backend", "minio");

        Map<String, Object> minio = (Map<String, Object>) services.get("minio");
        List<String> profiles = (List<String>) minio.get("profiles");
        assertThat(profiles).contains("storage");

        Map<String, Object> backend = (Map<String, Object>) services.get("backend");
        List<String> backendVolumes = (List<String>) backend.get("volumes");
        assertThat(backendVolumes).anySatisfy(v -> assertThat(v).contains("uploads-data:/app/data/uploads"));

        Map<String, Object> volumes = (Map<String, Object>) root.get("volumes");
        assertThat(volumes).containsKeys("uploads-data", "minio-data");
    }

    @Test
    @SuppressWarnings("unchecked")
    void dockerComposeDefinesOptionalQdrantRagProfileAndProviderEnv() throws IOException {
        Path composeFile = resolveRepoRoot().resolve("deploy/docker-compose.yml");
        assertThat(composeFile).isRegularFile();

        String rawYaml = Files.readString(composeFile, StandardCharsets.UTF_8);
        Object parsed = new Yaml().load(rawYaml);
        assertThat(parsed).isInstanceOf(Map.class);
        Map<String, Object> root = (Map<String, Object>) parsed;

        Map<String, Object> services = (Map<String, Object>) root.get("services");
        assertThat(services).containsKeys("backend", "qdrant");

        Map<String, Object> qdrant = (Map<String, Object>) services.get("qdrant");
        List<String> profiles = (List<String>) qdrant.get("profiles");
        assertThat(profiles).contains("rag");
        assertThat(String.valueOf(qdrant.get("image"))).contains("qdrant");
        List<String> qdrantVolumes = (List<String>) qdrant.get("volumes");
        assertThat(qdrantVolumes).anySatisfy(v -> assertThat(v).contains("qdrant-data:/qdrant/storage"));
        assertThat(qdrant.get("healthcheck")).isNotNull();

        Map<String, Object> backend = (Map<String, Object>) services.get("backend");
        Map<String, Object> env = (Map<String, Object>) backend.get("environment");
        assertThat(env).containsKeys("RAG_VECTOR_STORE_PROVIDER", "QDRANT_HOST", "QDRANT_PORT");
        assertThat(String.valueOf(env.get("RAG_VECTOR_STORE_PROVIDER"))).contains("qdrant");
        assertThat(env).containsKeys(
                "MAIL_HOST", "MAIL_PORT", "MAIL_USERNAME", "MAIL_PASSWORD", "MAIL_FROM",
                "MAIL_SSL_ENABLED", "APP_MAIL_ALLOW_DEV_FALLBACK",
                "APP_PAYMENT_PROVIDER", "APP_PAYMENT_MOCK_ENABLED",
                "ALIPAY_APP_ID", "ALIPAY_PRIVATE_KEY", "ALIPAY_PUBLIC_KEY",
                "ALIPAY_GATEWAY_URL", "ALIPAY_NOTIFY_URL", "ALIPAY_RETURN_URL");

        Map<String, Object> volumes = (Map<String, Object>) root.get("volumes");
        assertThat(volumes).containsKey("qdrant-data");
    }

    @Test
    void pkg2MigrationAndRollbackExistWithAllSevenTablesAndNeverDropReviewUniqueIndex() throws IOException {
        Path migrationsDir = resolveRepoRoot().resolve("database/migrations");
        Path upSql = migrationsDir.resolve("V20261231__saas_pkg2_storage_media_im_and_teaching_ops.sql");
        Path downSql = migrationsDir.resolve("R20261231__saas_pkg2_storage_media_im_and_teaching_ops.sql");

        assertThat(upSql).isRegularFile();
        assertThat(downSql).isRegularFile();

        String upContent = Files.readString(upSql, StandardCharsets.UTF_8);
        String downContent = Files.readString(downSql, StandardCharsets.UTF_8);

        for (String table : List.of(
                "sys_media_file",
                "biz_coach_schedule",
                "biz_coach_leave",
                "biz_vehicle",
                "biz_student_transfer_request",
                "biz_stage_review",
                "biz_review_appeal")) {
            assertThat(upContent).contains("CREATE TABLE IF NOT EXISTS `" + table + "`");
            assertThat(downContent).contains("DROP TABLE IF EXISTS `" + table + "`");
        }
        assertThat(upContent)
                .contains("APPEAL_EVIDENCE")
                .contains("COLLATE=utf8mb4_unicode_ci")
                .doesNotContainIgnoringCase("DROP INDEX `uk_student_user`")
                .doesNotContainIgnoringCase("DROP INDEX uk_student_user");
        assertThat(downContent)
                .doesNotContainIgnoringCase("DROP INDEX `uk_student_user`")
                .doesNotContainIgnoringCase("DROP INDEX uk_student_user");

        // R20261231 在同一张表上必须先 DROP INDEX 再 DROP COLUMN
        assertThat(downContent.indexOf("DROP INDEX `idx_appt_coach_range`"))
                .isGreaterThan(-1)
                .isLessThan(downContent.indexOf("DROP COLUMN `appointment_end_time`"));
        assertThat(downContent.indexOf("DROP INDEX `idx_student_permit_expire`"))
                .isGreaterThan(-1)
                .isLessThan(downContent.indexOf("DROP COLUMN `learning_permit_expire_date`"));
    }

    private static void assertWebSocketBlock(String content, String fileName, String expectedUpstream) {
        String wsBlock = extractLocationBlock(content, "location = /api/ws/chat");
        assertThat(wsBlock)
                .as("%s 应包含 WebSocket 精确匹配块 location = /api/ws/chat", fileName)
                .contains("proxy_pass " + expectedUpstream + ";")
                .contains("proxy_http_version 1.1;")
                .contains("proxy_set_header Upgrade $http_upgrade;")
                .contains("proxy_set_header Connection \"upgrade\";")
                .contains("proxy_read_timeout 3600s;");
    }

    private static String assertSseBlock(String content, String fileName, String expectedUpstream) {
        Pattern headerPattern = Pattern.compile("location\\s+~\\s+(\\S+)\\s*\\{");
        Matcher matcher = headerPattern.matcher(content);
        assertThat(matcher.find())
                .as("%s 应包含正则 SSE location 块", fileName)
                .isTrue();

        String rawRegex = matcher.group(1);
        Pattern sseRoutePattern = Pattern.compile(rawRegex);
        for (String ssePath : REQUIRED_SSE_PATHS) {
            assertThat(sseRoutePattern.matcher(ssePath).find())
                    .as("%s SSE 正则 [%s] 必须匹配 %s", fileName, rawRegex, ssePath)
                    .isTrue();
        }
        for (String nonSsePath : NON_SSE_PATHS) {
            assertThat(sseRoutePattern.matcher(nonSsePath).find())
                    .as("%s SSE 正则 [%s] 不应误匹配 %s", fileName, rawRegex, nonSsePath)
                    .isFalse();
        }

        String sseBlock = extractBlockFromOpeningBrace(content, matcher.end() - 1);
        assertThat(sseBlock)
                .as("%s SSE location 块必须禁缓冲并设置长连接超时", fileName)
                .contains("proxy_pass " + expectedUpstream + ";")
                .contains("proxy_http_version 1.1;")
                .contains("proxy_set_header Connection \"\";")
                .contains("proxy_buffering off;")
                .contains("proxy_cache off;")
                .contains("gzip off;")
                .contains("chunked_transfer_encoding on;")
                .contains("add_header X-Accel-Buffering no always;")
                .contains("proxy_read_timeout 300s;");
        return sseBlock;
    }

    private static void assertBalancedBraces(String content, String fileName) {
        int depth = 0;
        for (int i = 0; i < content.length(); i++) {
            char c = content.charAt(i);
            if (c == '{') {
                depth++;
            } else if (c == '}') {
                depth--;
                assertThat(depth)
                        .as("%s 存在多余右大括号", fileName)
                        .isGreaterThanOrEqualTo(0);
            }
        }
        assertThat(depth)
                .as("%s 大括号未成对闭合", fileName)
                .isZero();
    }

    private static String extractLocationBlock(String content, String locationHeader) {
        int idx = content.indexOf(locationHeader);
        assertThat(idx)
                .as("未找到配置块: %s", locationHeader)
                .isGreaterThanOrEqualTo(0);
        int openBrace = content.indexOf('{', idx);
        assertThat(openBrace).isGreaterThan(idx);
        return extractBlockFromOpeningBrace(content, openBrace);
    }

    private static String extractBlockFromOpeningBrace(String content, int openBraceIdx) {
        int depth = 0;
        for (int i = openBraceIdx; i < content.length(); i++) {
            char c = content.charAt(i);
            if (c == '{') {
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0) {
                    return content.substring(openBraceIdx, i + 1);
                }
            }
        }
        throw new AssertionError("配置块未闭合，起始位置=" + openBraceIdx);
    }

    private static Path resolveRepoRoot() {
        Path cwd = Path.of("").toAbsolutePath().normalize();
        if (Files.isRegularFile(cwd.resolve("deploy/nginx.conf"))) {
            return cwd;
        }
        Path parent = cwd.getParent();
        if (parent != null && Files.isRegularFile(parent.resolve("deploy/nginx.conf"))) {
            return parent;
        }
        throw new IllegalStateException("无法定位仓库根目录，当前目录=" + cwd);
    }
}
