package com.jiakao.ydt.storage;

import com.jiakao.ydt.common.exception.BusinessException;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 纯 JDK 17 {@link HttpClient} + {@link AwsSigV4Signer} 实现的 S3 兼容对象存储适配器（包 2 §3.1）。
 * 零重型 SDK 依赖，原生兼容 MinIO（path-style）、阿里云 OSS 与腾讯云 COS（virtual-hosted）。
 */
@Slf4j
public class S3CompatibleObjectStorageService implements ObjectStorageService {

    private final URI endpointUri;
    private final String bucket;
    private final String region;
    private final String accessKey;
    private final String secretKey;
    private final boolean pathStyleAccess;
    private final Duration readTimeout;
    private final HttpClient httpClient;
    private final AwsSigV4Signer signer;
    private final Clock clock;

    public S3CompatibleObjectStorageService(StorageProperties.S3 config) {
        this(config, new AwsSigV4Signer(), Clock.systemUTC());
    }

    public S3CompatibleObjectStorageService(StorageProperties.S3 config, AwsSigV4Signer signer, Clock clock) {
        if (config == null) {
            throw new IllegalStateException("S3 对象存储配置不能为空");
        }
        String rawEndpoint = requireNonBlank(config.getEndpoint(), "app.storage.s3.endpoint");
        this.bucket = requireNonBlank(config.getBucket(), "app.storage.s3.bucket");
        this.accessKey = requireNonBlank(config.getAccessKey(), "app.storage.s3.access-key");
        this.secretKey = requireNonBlank(config.getSecretKey(), "app.storage.s3.secret-key");
        this.region = (config.getRegion() == null || config.getRegion().isBlank())
                ? "us-east-1" : config.getRegion().trim();
        this.pathStyleAccess = config.isPathStyleAccess();

        URI parsed;
        try {
            parsed = URI.create(rawEndpoint.endsWith("/") ? rawEndpoint.substring(0, rawEndpoint.length() - 1) : rawEndpoint);
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException("S3 endpoint 格式非法", ex);
        }
        String scheme = parsed.getScheme();
        if ((!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme))
                || parsed.getHost() == null || parsed.getHost().isBlank()) {
            throw new IllegalStateException("S3 endpoint 仅允许有效的 http:// 或 https:// 地址");
        }

        if (config.getAllowedHosts() != null && !config.getAllowedHosts().isBlank()) {
            Set<String> allowed = Arrays.stream(config.getAllowedHosts().split(","))
                    .map(String::trim)
                    .filter(s -> !s.isEmpty())
                    .map(s -> s.toLowerCase(Locale.ROOT))
                    .collect(Collectors.toSet());
            if (!allowed.contains(parsed.getHost().toLowerCase(Locale.ROOT))) {
                throw new IllegalStateException("S3 endpoint 主机不在 app.storage.s3.allowed-hosts 白名单中");
            }
        }

        this.endpointUri = parsed;
        int connectSec = Math.max(1, config.getConnectTimeoutSeconds());
        int readSec = Math.max(1, config.getReadTimeoutSeconds());
        this.readTimeout = Duration.ofSeconds(readSec);
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(connectSec))
                .build();
        this.signer = signer == null ? new AwsSigV4Signer() : signer;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    @Override
    public String providerName() {
        return PROVIDER_S3;
    }

    @Override
    public void putObject(String objectKey, byte[] data, String contentType) {
        if (data == null) {
            throw new BusinessException(400, "文件内容不能为空");
        }
        URI targetUri = buildObjectUri(objectKey);
        String ct = (contentType == null || contentType.isBlank()) ? "application/octet-stream" : contentType;
        AwsSigV4Signer.SignedRequest signed = signer.sign(
                "PUT", targetUri, region, accessKey, secretKey, data, Map.of("content-type", ct), clock.instant());

        HttpRequest request = HttpRequest.newBuilder(targetUri)
                .timeout(readTimeout)
                .header(AwsSigV4Signer.HEADER_AUTHORIZATION, signed.authorization())
                .header(AwsSigV4Signer.HEADER_AMZ_DATE, signed.amzDate())
                .header(AwsSigV4Signer.HEADER_AMZ_CONTENT_SHA256, signed.contentSha256())
                .header("Content-Type", ct)
                .PUT(HttpRequest.BodyPublishers.ofByteArray(data))
                .build();

        HttpResponse<byte[]> resp = send(request, "PUT", objectKey);
        if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
            log.error("s3_put_failed key={} status={}", objectKey, resp.statusCode());
            throw new BusinessException(502, "对象存储写入失败");
        }
    }

    @Override
    public StoredObjectData getObject(String objectKey) {
        URI targetUri = buildObjectUri(objectKey);
        AwsSigV4Signer.SignedRequest signed = signer.sign(
                "GET", targetUri, region, accessKey, secretKey, null, Map.of(), clock.instant());

        HttpRequest request = HttpRequest.newBuilder(targetUri)
                .timeout(readTimeout)
                .header(AwsSigV4Signer.HEADER_AUTHORIZATION, signed.authorization())
                .header(AwsSigV4Signer.HEADER_AMZ_DATE, signed.amzDate())
                .header(AwsSigV4Signer.HEADER_AMZ_CONTENT_SHA256, signed.contentSha256())
                .GET()
                .build();

        HttpResponse<byte[]> resp = send(request, "GET", objectKey);
        if (resp.statusCode() == 404) {
            return null;
        }
        if (resp.statusCode() != 200) {
            log.error("s3_get_failed key={} status={}", objectKey, resp.statusCode());
            throw new BusinessException(502, "对象存储读取失败");
        }
        byte[] body = resp.body() == null ? new byte[0] : resp.body();
        String ct = resp.headers().firstValue("Content-Type").orElse("application/octet-stream");
        return new StoredObjectData(body, ct, body.length);
    }

    @Override
    public void deleteObject(String objectKey) {
        URI targetUri = buildObjectUri(objectKey);
        AwsSigV4Signer.SignedRequest signed = signer.sign(
                "DELETE", targetUri, region, accessKey, secretKey, null, Map.of(), clock.instant());

        HttpRequest request = HttpRequest.newBuilder(targetUri)
                .timeout(readTimeout)
                .header(AwsSigV4Signer.HEADER_AUTHORIZATION, signed.authorization())
                .header(AwsSigV4Signer.HEADER_AMZ_DATE, signed.amzDate())
                .header(AwsSigV4Signer.HEADER_AMZ_CONTENT_SHA256, signed.contentSha256())
                .DELETE()
                .build();

        HttpResponse<byte[]> resp = send(request, "DELETE", objectKey);
        if (resp.statusCode() != 200 && resp.statusCode() != 204 && resp.statusCode() != 404) {
            log.error("s3_delete_failed key={} status={}", objectKey, resp.statusCode());
            throw new BusinessException(502, "对象存储删除失败");
        }
    }

    @Override
    public boolean exists(String objectKey) {
        URI targetUri = buildObjectUri(objectKey);
        AwsSigV4Signer.SignedRequest signed = signer.sign(
                "HEAD", targetUri, region, accessKey, secretKey, null, Map.of(), clock.instant());

        HttpRequest request = HttpRequest.newBuilder(targetUri)
                .timeout(readTimeout)
                .header(AwsSigV4Signer.HEADER_AUTHORIZATION, signed.authorization())
                .header(AwsSigV4Signer.HEADER_AMZ_DATE, signed.amzDate())
                .header(AwsSigV4Signer.HEADER_AMZ_CONTENT_SHA256, signed.contentSha256())
                .method("HEAD", HttpRequest.BodyPublishers.noBody())
                .build();

        HttpResponse<byte[]> resp = send(request, "HEAD", objectKey);
        if (resp.statusCode() == 200) {
            return true;
        }
        if (resp.statusCode() == 404) {
            return false;
        }
        log.error("s3_head_failed key={} status={}", objectKey, resp.statusCode());
        throw new BusinessException(502, "对象存储探测失败");
    }

    URI buildObjectUri(String objectKey) {
        LocalDiskObjectStorageService.validateObjectKey(objectKey);
        String scheme = endpointUri.getScheme();
        String host = endpointUri.getHost();
        int port = endpointUri.getPort();
        String portPart = port == -1 ? "" : ":" + port;
        if (pathStyleAccess) {
            String basePath = endpointUri.getRawPath();
            if (basePath == null || "/".equals(basePath)) {
                basePath = "";
            }
            return URI.create(scheme + "://" + host + portPart + basePath + "/" + bucket + "/" + objectKey);
        }
        return URI.create(scheme + "://" + bucket + "." + host + portPart + "/" + objectKey);
    }

    private HttpResponse<byte[]> send(HttpRequest request, String op, String objectKey) {
        try {
            return httpClient.send(request, HttpResponse.BodyHandlers.ofByteArray());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            log.error("s3_io_interrupted op={} key={}", op, objectKey, ex);
            throw new BusinessException(502, "对象存储请求被中断");
        } catch (IOException ex) {
            log.error("s3_io_failed op={} key={} error={}", op, objectKey, ex.getMessage());
            throw new BusinessException(502, "对象存储服务暂不可用");
        }
    }

    private static String requireNonBlank(String value, String propertyName) {
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("S3 对象存储缺少必填配置: " + propertyName);
        }
        return value.trim();
    }
}
