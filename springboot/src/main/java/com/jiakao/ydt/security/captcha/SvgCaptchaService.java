package com.jiakao.ydt.security.captcha;

import com.jiakao.ydt.security.state.SecurityStateStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * 纯 Java 矢量路径 SVG 算术验证码服务（§4.2 / AC-S1-05）：
 * 零 AWT/系统字体依赖，确保精简 Linux/Docker 镜像与 Windows 渲染 100% 一致；
 * 答案存于 {@link SecurityStateStore}，单次校验即消费销毁防重放。
 */
@Service
public class SvgCaptchaService {

    private static final String KEY_PREFIX = "sec:captcha:";
    private static final int SVG_WIDTH = 148;
    private static final int SVG_HEIGHT = 44;

    private static final String[] INK_PALETTE = {
            "#1E3A8A", "#0F4C81", "#1D4ED8", "#0F766E", "#4338CA", "#334155"
    };

    private static final String[] NOISE_PALETTE = {
            "#93C5FD", "#CBD5E1", "#A5B4FC", "#99F6E4", "#BFDBFE"
    };

    /**
     * 12x18 坐标盒内的纯矢量路径字形，零外部字体依赖。
     */
    private static final Map<Character, String> GLYPH_PATHS = Map.ofEntries(
            Map.entry('0', "M 2,4 C 2,1 10,1 10,4 L 10,14 C 10,17 2,17 2,14 Z M 3,13 L 9,5"),
            Map.entry('1', "M 3,5 L 6,2 L 6,16 M 3,16 L 9,16"),
            Map.entry('2', "M 2,5 C 2,1 10,1 10,5 C 10,9 2,12 2,16 L 10,16"),
            Map.entry('3', "M 2,4 C 3,1 10,1 10,5 C 10,8 7,9 5,9 C 8,9 10,11 10,13 C 10,17 3,17 2,14"),
            Map.entry('4', "M 8,16 L 8,2 L 2,11 L 11,11"),
            Map.entry('5', "M 10,2 L 3,2 L 2,9 C 4,7 10,8 10,12 C 10,16 4,17 2,14"),
            Map.entry('6', "M 9,3 C 6,1 2,4 2,10 C 2,15 5,17 8,16 C 11,15 11,10 8,9 C 5,8 2,10 2,12"),
            Map.entry('7', "M 2,2 L 10,2 L 4,16"),
            Map.entry('8', "M 6,9 C 2,9 2,2 6,2 C 10,2 10,9 6,9 C 10,9 11,16 6,16 C 1,16 2,9 6,9"),
            Map.entry('9', "M 10,8 C 10,12 7,17 3,15 M 10,7 C 10,3 6,1 3,3 C 1,5 2,10 6,10 C 8,10 10,9 10,7"),
            Map.entry('+', "M 6,4 L 6,14 M 1,9 L 11,9"),
            Map.entry('-', "M 2,9 L 10,9"),
            Map.entry('=', "M 2,6 L 10,6 M 2,12 L 10,12"),
            Map.entry('?', "M 3,5 C 3,1 10,1 10,5 C 10,8 6,9 6,12 M 6,15 L 6,16")
    );

    private final SecurityStateStore stateStore;
    private final int expireSeconds;
    private final SecureRandom random = new SecureRandom();

    record GeneratedCaptcha(CaptchaVO vo, String expression, String answer) {
    }

    @Autowired
    public SvgCaptchaService(
            SecurityStateStore stateStore,
            @Value("${app.security.captcha-ttl-seconds:180}") int expireSeconds) {
        this.stateStore = Objects.requireNonNull(stateStore, "stateStore");
        this.expireSeconds = Math.max(30, expireSeconds);
    }

    public CaptchaVO generate() {
        return generateWithAnswer().vo();
    }

    GeneratedCaptcha generateWithAnswer() {
        boolean addition = random.nextBoolean();
        int left;
        int right;
        int answer;
        char operator;
        if (addition) {
            left = 2 + random.nextInt(18);
            right = 1 + random.nextInt(9);
            answer = left + right;
            operator = '+';
        } else {
            left = 6 + random.nextInt(14);
            right = 1 + random.nextInt(Math.min(9, left - 1));
            answer = left - right;
            operator = '-';
        }
        String expression = left + " " + operator + " " + right + " = ?";
        String answerText = String.valueOf(answer);
        String captchaId = UUID.randomUUID().toString().replace("-", "");

        stateStore.put(KEY_PREFIX + captchaId, answerText, Duration.ofSeconds(expireSeconds));

        String svg = renderSvg(expression);
        String svgDataUri = "data:image/svg+xml;base64,"
                + Base64.getEncoder().encodeToString(svg.getBytes(StandardCharsets.UTF_8));
        return new GeneratedCaptcha(new CaptchaVO(captchaId, svgDataUri, expireSeconds), expression, answerText);
    }

    public boolean verifyAndConsume(String captchaId, String code) {
        if (captchaId == null || captchaId.isBlank() || code == null || code.isBlank()) {
            return false;
        }
        Optional<String> expected = stateStore.consumeOnce(KEY_PREFIX + captchaId.trim());
        return expected.isPresent() && expected.get().trim().equalsIgnoreCase(code.trim());
    }

    private String renderSvg(String expression) {
        StringBuilder sb = new StringBuilder(1024);
        sb.append("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"").append(SVG_WIDTH)
                .append("\" height=\"").append(SVG_HEIGHT)
                .append("\" viewBox=\"0 0 ").append(SVG_WIDTH).append(' ').append(SVG_HEIGHT).append("\">");
        sb.append("<rect width=\"100%\" height=\"100%\" rx=\"8\" fill=\"#F1F5F9\"/>");

        // Interference lines & gentle curves
        for (int i = 0; i < 4; i++) {
            int x1 = random.nextInt(SVG_WIDTH / 3);
            int y1 = 4 + random.nextInt(SVG_HEIGHT - 8);
            int cx = SVG_WIDTH / 3 + random.nextInt(SVG_WIDTH / 3);
            int cy = random.nextInt(SVG_HEIGHT);
            int x2 = SVG_WIDTH * 2 / 3 + random.nextInt(SVG_WIDTH / 3);
            int y2 = 4 + random.nextInt(SVG_HEIGHT - 8);
            String color = NOISE_PALETTE[random.nextInt(NOISE_PALETTE.length)];
            sb.append("<path d=\"M ").append(x1).append(',').append(y1)
                    .append(" Q ").append(cx).append(',').append(cy)
                    .append(' ').append(x2).append(',').append(y2)
                    .append("\" stroke=\"").append(color)
                    .append("\" stroke-width=\"1.4\" fill=\"none\" opacity=\"0.75\"/>");
        }

        // Vector glyph rendering (no font dependency)
        String compact = expression.replace(" ", "");
        int count = compact.length();
        double slot = (SVG_WIDTH - 20.0) / Math.max(1, count);
        for (int i = 0; i < count; i++) {
            char ch = compact.charAt(i);
            String path = GLYPH_PATHS.get(ch);
            if (path == null) {
                continue;
            }
            int tx = (int) Math.round(10 + i * slot + (slot - 12) / 2.0);
            int ty = 12 + random.nextInt(5) - 2;
            int angle = random.nextInt(19) - 9;
            String color = INK_PALETTE[random.nextInt(INK_PALETTE.length)];
            sb.append("<g transform=\"translate(").append(tx).append(',').append(ty)
                    .append(") rotate(").append(angle).append(" 6 9)\">")
                    .append("<path d=\"").append(path)
                    .append("\" stroke=\"").append(color)
                    .append("\" stroke-width=\"2.4\" stroke-linecap=\"round\" stroke-linejoin=\"round\" fill=\"none\"/>")
                    .append("</g>");
        }

        // Subtle noise dots
        for (int i = 0; i < 18; i++) {
            int cx = 6 + random.nextInt(SVG_WIDTH - 12);
            int cy = 4 + random.nextInt(SVG_HEIGHT - 8);
            String color = NOISE_PALETTE[random.nextInt(NOISE_PALETTE.length)];
            sb.append("<circle cx=\"").append(cx).append("\" cy=\"").append(cy)
                    .append("\" r=\"1.2\" fill=\"").append(color).append("\" opacity=\"0.85\"/>");
        }

        sb.append("</svg>");
        return sb.toString();
    }
}
