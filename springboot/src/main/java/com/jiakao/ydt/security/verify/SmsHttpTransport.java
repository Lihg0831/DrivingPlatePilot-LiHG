package com.jiakao.ydt.security.verify;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;

/**
 * 纯 JDK 17 {@link HttpClient} 轻量 HTTP 传输抽象，便于阿里云/腾讯云短信通道在单测中无缝替换。
 */
public interface SmsHttpTransport {

    HttpResult post(URI uri, Map<String, String> headers, String body, Duration readTimeout)
            throws IOException, InterruptedException;

    record HttpResult(int statusCode, String body) {
    }

    static SmsHttpTransport defaultJdkTransport(Duration connectTimeout) {
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(connectTimeout == null ? Duration.ofSeconds(5) : connectTimeout)
                .build();
        return (uri, headers, body, readTimeout) -> {
            HttpRequest.Builder builder = HttpRequest.newBuilder(uri)
                    .timeout(readTimeout == null ? Duration.ofSeconds(8) : readTimeout)
                    .POST(HttpRequest.BodyPublishers.ofString(body == null ? "" : body));
            if (headers != null) {
                headers.forEach(builder::header);
            }
            HttpResponse<String> response = client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
            return new HttpResult(response.statusCode(), response.body());
        };
    }
}
