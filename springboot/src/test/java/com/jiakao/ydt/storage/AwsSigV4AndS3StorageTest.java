package com.jiakao.ydt.storage;

import com.jiakao.ydt.common.exception.BusinessException;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AwsSigV4AndS3StorageTest {

    private HttpServer server;

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
            server = null;
        }
    }

    @Test
    void awsSigV4ProducesDeterministicCanonicalRequestAndSignature() {
        AwsSigV4Signer signer = new AwsSigV4Signer();
        URI uri = URI.create("http://127.0.0.1:9000/ydt-media/avatar/2026/12/29/sample.png");
        Instant ts = Instant.parse("2026-12-29T08:30:00Z");
        byte[] body = "hello-sigv4".getBytes(StandardCharsets.UTF_8);

        AwsSigV4Signer.SignedRequest signed1 = signer.sign(
                "PUT", uri, "us-east-1", "AKIAEXAMPLE", "SECRETEXAMPLEKEY",
                body, Map.of("content-type", "image/png"), ts);
        AwsSigV4Signer.SignedRequest signed2 = signer.sign(
                "PUT", uri, "us-east-1", "AKIAEXAMPLE", "SECRETEXAMPLEKEY",
                body, Map.of("content-type", "image/png"), ts);

        assertThat(signed1.amzDate()).isEqualTo("20261229T083000Z");
        assertThat(signed1.authorization())
                .startsWith("AWS4-HMAC-SHA256 Credential=AKIAEXAMPLE/20261229/us-east-1/s3/aws4_request, ")
                .contains("SignedHeaders=content-type;host;x-amz-content-sha256;x-amz-date, ")
                .contains("Signature=")
                .isEqualTo(signed2.authorization());
        assertThat(signed1.contentSha256()).hasSize(64);
        assertThat(signed1.canonicalRequest())
                .startsWith("PUT\n/ydt-media/avatar/2026/12/29/sample.png\n\n");

        // Payload change produces different hash & signature
        AwsSigV4Signer.SignedRequest different = signer.sign(
                "PUT", uri, "us-east-1", "AKIAEXAMPLE", "SECRETEXAMPLEKEY",
                "other-body".getBytes(StandardCharsets.UTF_8), Map.of("content-type", "image/png"), ts);
        assertThat(different.contentSha256()).isNotEqualTo(signed1.contentSha256());
        assertThat(different.authorization()).isNotEqualTo(signed1.authorization());
    }

    @Test
    void s3CompatibleAdapterPerformsPutHeadGetDeleteRoundTripAgainstHttpStub() throws IOException {
        Map<String, byte[]> store = new ConcurrentHashMap<>();
        Map<String, String> types = new ConcurrentHashMap<>();
        CopyOnWriteArrayList<String> observedAuthHeaders = new CopyOnWriteArrayList<>();

        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String auth = exchange.getRequestHeaders().getFirst("Authorization");
            String amzDate = exchange.getRequestHeaders().getFirst("x-amz-date");
            String payloadSha = exchange.getRequestHeaders().getFirst("x-amz-content-sha256");
            if (auth == null || !auth.startsWith("AWS4-HMAC-SHA256 ") || amzDate == null || payloadSha == null) {
                exchange.sendResponseHeaders(403, -1);
                exchange.close();
                return;
            }
            observedAuthHeaders.add(exchange.getRequestMethod() + ":" + exchange.getRequestURI().getPath() + ":" + auth);

            String path = exchange.getRequestURI().getPath();
            String method = exchange.getRequestMethod();
            switch (method) {
                case "PUT" -> {
                    byte[] body = exchange.getRequestBody().readAllBytes();
                    store.put(path, body);
                    String ct = exchange.getRequestHeaders().getFirst("Content-Type");
                    types.put(path, ct == null ? "application/octet-stream" : ct);
                    exchange.sendResponseHeaders(200, -1);
                }
                case "HEAD" -> {
                    if (store.containsKey(path)) {
                        exchange.getResponseHeaders().add("Content-Type", types.get(path));
                        exchange.sendResponseHeaders(200, -1);
                    } else {
                        exchange.sendResponseHeaders(404, -1);
                    }
                }
                case "GET" -> {
                    byte[] data = store.get(path);
                    if (data == null) {
                        exchange.sendResponseHeaders(404, -1);
                    } else {
                        exchange.getResponseHeaders().add("Content-Type", types.get(path));
                        exchange.sendResponseHeaders(200, data.length);
                        try (OutputStream os = exchange.getResponseBody()) {
                            os.write(data);
                        }
                    }
                }
                case "DELETE" -> {
                    store.remove(path);
                    types.remove(path);
                    exchange.sendResponseHeaders(204, -1);
                }
                default -> exchange.sendResponseHeaders(405, -1);
            }
            exchange.close();
        });
        server.start();

        int port = server.getAddress().getPort();
        StorageProperties.S3 cfg = new StorageProperties.S3();
        cfg.setEndpoint("http://127.0.0.1:" + port);
        cfg.setBucket("ydt-media");
        cfg.setRegion("us-east-1");
        cfg.setAccessKey("minioadmin");
        cfg.setSecretKey("minioadmin123");
        cfg.setPathStyleAccess(true);

        Clock fixedClock = Clock.fixed(Instant.parse("2026-12-29T09:00:00Z"), ZoneOffset.UTC);
        S3CompatibleObjectStorageService s3 = new S3CompatibleObjectStorageService(cfg, new AwsSigV4Signer(), fixedClock);
        assertThat(s3.providerName()).isEqualTo(ObjectStorageService.PROVIDER_S3);

        String key = "chat_media/2026/12/29/voice01.webm";
        byte[] content = "webm-audio-sample".getBytes(StandardCharsets.UTF_8);

        assertThat(s3.exists(key)).isFalse();
        assertThat(s3.getObject(key)).isNull();

        s3.putObject(key, content, "audio/webm");
        assertThat(s3.exists(key)).isTrue();

        StoredObjectData fetched = s3.getObject(key);
        assertThat(fetched).isNotNull();
        assertThat(fetched.content()).isEqualTo(content);
        assertThat(fetched.contentType()).isEqualTo("audio/webm");
        assertThat(fetched.contentLength()).isEqualTo(content.length);

        s3.deleteObject(key);
        assertThat(s3.exists(key)).isFalse();
        assertThat(s3.getObject(key)).isNull();

        assertThat(observedAuthHeaders).hasSize(8);
        assertThat(observedAuthHeaders)
                .anySatisfy(h -> assertThat(h).startsWith("PUT:/ydt-media/chat_media/2026/12/29/voice01.webm:AWS4-HMAC-SHA256 "));
    }

    @Test
    void validatesS3ConfigSchemeCredentialsAllowedHostsAndVirtualHostedStyle() {
        StorageProperties.S3 badScheme = new StorageProperties.S3();
        badScheme.setEndpoint("ftp://127.0.0.1:9000");
        badScheme.setBucket("ydt-media");
        badScheme.setAccessKey("ak");
        badScheme.setSecretKey("sk");
        assertThatThrownBy(() -> new S3CompatibleObjectStorageService(badScheme))
                .isInstanceOf(IllegalStateException.class);

        StorageProperties.S3 ssrfHost = new StorageProperties.S3();
        ssrfHost.setEndpoint("https://evil.example.com");
        ssrfHost.setBucket("ydt-media");
        ssrfHost.setAccessKey("ak");
        ssrfHost.setSecretKey("sk");
        ssrfHost.setAllowedHosts("oss-cn-hangzhou.aliyuncs.com,minio");
        assertThatThrownBy(() -> new S3CompatibleObjectStorageService(ssrfHost))
                .isInstanceOf(IllegalStateException.class);

        StorageProperties.S3 vhost = new StorageProperties.S3();
        vhost.setEndpoint("https://oss-cn-hangzhou.aliyuncs.com");
        vhost.setBucket("ydt-media");
        vhost.setAccessKey("ak");
        vhost.setSecretKey("sk");
        vhost.setPathStyleAccess(false);
        vhost.setAllowedHosts("oss-cn-hangzhou.aliyuncs.com");
        S3CompatibleObjectStorageService s3Vhost = new S3CompatibleObjectStorageService(vhost);
        assertThat(s3Vhost.buildObjectUri("avatar/2026/12/29/a.jpg").toString())
                .isEqualTo("https://ydt-media.oss-cn-hangzhou.aliyuncs.com/avatar/2026/12/29/a.jpg");
    }
}
