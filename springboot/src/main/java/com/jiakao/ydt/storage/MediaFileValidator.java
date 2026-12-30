package com.jiakao.ydt.storage;

import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;

/**
 * 媒体文件 Magic Byte 魔数校验与分作用域权限/大小矩阵（包 2 §3.2）。
 * 绝不轻信客户端 Content-Type 或文件名扩展名，彻底拒收 SVG / HTML / 脚本 / ZIP 伪装文件。
 */
@Component
public class MediaFileValidator {

    public static final String SCOPE_AVATAR = "AVATAR";
    public static final String SCOPE_QUALIFICATION_DOC = "QUALIFICATION_DOC";
    public static final String SCOPE_APPEAL_EVIDENCE = "APPEAL_EVIDENCE";
    public static final String SCOPE_QUESTION_IMAGE = "QUESTION_IMAGE";
    public static final String SCOPE_VENUE_MAP = "VENUE_MAP";
    public static final String SCOPE_CHAT_MEDIA = "CHAT_MEDIA";

    public static final String VISIBILITY_PUBLIC = "PUBLIC";
    public static final String VISIBILITY_PRIVATE = "PRIVATE";

    public static final String CATEGORY_IMAGE = "IMAGE";
    public static final String CATEGORY_AUDIO = "AUDIO";

    public static final long MAX_BYTES_2MB = 2L * 1024 * 1024;
    public static final long MAX_BYTES_3MB = 3L * 1024 * 1024;
    public static final long MAX_BYTES_5MB = 5L * 1024 * 1024;

    private static final Set<String> STATIC_IMAGE_MIMES = Set.of("image/jpeg", "image/png", "image/webp");
    private static final Set<String> ALL_IMAGE_MIMES = Set.of("image/jpeg", "image/png", "image/webp", "image/gif");

    public record DetectedType(
            String mimeType,
            String extension,
            String category
    ) {
    }

    public record ValidatedMedia(
            String scope,
            String visibility,
            String category,
            String mimeType,
            String extension,
            long sizeBytes,
            String sha256,
            Integer durationSec,
            Integer width,
            Integer height,
            String safeOriginalFilename
    ) {
    }

    public DetectedType detectMediaType(byte[] data) {
        if (data == null || data.length < 4) {
            throw new BusinessException(400, "文件内容为空或已损坏");
        }
        if (looksLikeMarkupOrArchive(data)) {
            throw new BusinessException(400, "不支持的文件类型或文件内容存在安全风险");
        }

        // JPEG: FF D8 FF
        if ((data[0] & 0xFF) == 0xFF && (data[1] & 0xFF) == 0xD8 && (data[2] & 0xFF) == 0xFF) {
            return new DetectedType("image/jpeg", "jpg", CATEGORY_IMAGE);
        }
        // PNG: 89 50 4E 47 0D 0A 1A 0A
        if (data.length >= 8
                && (data[0] & 0xFF) == 0x89 && data[1] == 0x50 && data[2] == 0x4E && data[3] == 0x47
                && data[4] == 0x0D && data[5] == 0x0A && data[6] == 0x1A && data[7] == 0x0A) {
            return new DetectedType("image/png", "png", CATEGORY_IMAGE);
        }
        // RIFF container: WEBP or WAV
        if (data.length >= 12
                && data[0] == 'R' && data[1] == 'I' && data[2] == 'F' && data[3] == 'F') {
            if (data[8] == 'W' && data[9] == 'E' && data[10] == 'B' && data[11] == 'P') {
                return new DetectedType("image/webp", "webp", CATEGORY_IMAGE);
            }
            if (data[8] == 'W' && data[9] == 'A' && data[10] == 'V' && data[11] == 'E') {
                return new DetectedType("audio/wav", "wav", CATEGORY_AUDIO);
            }
        }
        // GIF: GIF87a / GIF89a
        if (data.length >= 6
                && data[0] == 'G' && data[1] == 'I' && data[2] == 'F' && data[3] == '8'
                && (data[4] == '7' || data[4] == '9') && data[5] == 'a') {
            return new DetectedType("image/gif", "gif", CATEGORY_IMAGE);
        }
        // WebM / EBML: 1A 45 DF A3
        if ((data[0] & 0xFF) == 0x1A && (data[1] & 0xFF) == 0x45
                && (data[2] & 0xFF) == 0xDF && (data[3] & 0xFF) == 0xA3) {
            return new DetectedType("audio/webm", "webm", CATEGORY_AUDIO);
        }
        // OGG: OggS
        if (data[0] == 'O' && data[1] == 'g' && data[2] == 'g' && data[3] == 'S') {
            return new DetectedType("audio/ogg", "ogg", CATEGORY_AUDIO);
        }
        // ISO BMFF MP4/M4A: offset 4..7 == "ftyp"
        if (data.length >= 12
                && data[4] == 'f' && data[5] == 't' && data[6] == 'y' && data[7] == 'p') {
            return new DetectedType("audio/mp4", "m4a", CATEGORY_AUDIO);
        }
        // MP3: ID3 tag or MPEG frame sync FF FB / FF F3 / FF F2
        if ((data[0] == 'I' && data[1] == 'D' && data[2] == '3')
                || ((data[0] & 0xFF) == 0xFF
                && ((data[1] & 0xFF) == 0xFB || (data[1] & 0xFF) == 0xF3 || (data[1] & 0xFF) == 0xF2))) {
            return new DetectedType("audio/mpeg", "mp3", CATEGORY_AUDIO);
        }

        throw new BusinessException(400, "不支持的文件格式，请上传受支持的图片或语音文件");
    }

    public ValidatedMedia validateOnboarding(byte[] data, String originalFilename) {
        DetectedType detected = detectMediaType(data);
        if (!STATIC_IMAGE_MIMES.contains(detected.mimeType())) {
            throw new BusinessException(400, "资质附件仅支持 JPG、PNG、WEBP 格式图片");
        }
        if (data.length > MAX_BYTES_5MB) {
            throw new BusinessException(400, "资质附件大小不能超过 5 MB");
        }
        int[] dims = extractDimensions(data, detected.mimeType());
        return new ValidatedMedia(
                SCOPE_QUALIFICATION_DOC,
                VISIBILITY_PRIVATE,
                detected.category(),
                detected.mimeType(),
                detected.extension(),
                data.length,
                AwsSigV4Signer.sha256Hex(data),
                null,
                dims[0] > 0 ? dims[0] : null,
                dims[1] > 0 ? dims[1] : null,
                sanitizeFilename(originalFilename, detected.extension())
        );
    }

    public ValidatedMedia validate(
            String rawScope,
            byte[] data,
            String originalFilename,
            String roleCode,
            boolean isGuest,
            Integer durationSec) {
        if (rawScope == null || rawScope.isBlank()) {
            throw new BusinessException(400, "文件业务作用域不能为空");
        }
        String scope = rawScope.trim().toUpperCase(Locale.ROOT);
        DetectedType detected = detectMediaType(data);
        String normalizedRole = roleCode == null ? "" : roleCode.trim().toUpperCase(Locale.ROOT);

        String visibility;
        Integer validatedDuration = null;

        switch (scope) {
            case SCOPE_AVATAR -> {
                if (isGuest) {
                    throw new BusinessException(403, "游客不支持上传头像");
                }
                if (!STATIC_IMAGE_MIMES.contains(detected.mimeType())) {
                    throw new BusinessException(400, "头像仅支持 JPG、PNG、WEBP 格式图片");
                }
                if (data.length > MAX_BYTES_2MB) {
                    throw new BusinessException(400, "头像大小不能超过 2 MB");
                }
                visibility = VISIBILITY_PUBLIC;
            }
            case SCOPE_QUALIFICATION_DOC -> {
                if (isGuest || (!Roles.SCHOOL.equals(normalizedRole)
                        && !Roles.COACH.equals(normalizedRole)
                        && !Roles.ADMIN.equals(normalizedRole))) {
                    throw new BusinessException(403, "当前角色无权上传资质附件");
                }
                if (!STATIC_IMAGE_MIMES.contains(detected.mimeType())) {
                    throw new BusinessException(400, "资质附件仅支持 JPG、PNG、WEBP 格式图片");
                }
                if (data.length > MAX_BYTES_5MB) {
                    throw new BusinessException(400, "资质附件大小不能超过 5 MB");
                }
                visibility = VISIBILITY_PRIVATE;
            }
            case SCOPE_APPEAL_EVIDENCE -> {
                if (isGuest || (!Roles.SCHOOL.equals(normalizedRole) && !Roles.ADMIN.equals(normalizedRole))) {
                    throw new BusinessException(403, "仅驾校或平台管理员可上传评价申诉佐证图");
                }
                if (!STATIC_IMAGE_MIMES.contains(detected.mimeType())) {
                    throw new BusinessException(400, "申诉佐证仅支持 JPG、PNG、WEBP 格式图片");
                }
                if (data.length > MAX_BYTES_5MB) {
                    throw new BusinessException(400, "申诉佐证图片大小不能超过 5 MB");
                }
                visibility = VISIBILITY_PRIVATE;
            }
            case SCOPE_QUESTION_IMAGE -> {
                if (isGuest || !Roles.ADMIN.equals(normalizedRole)) {
                    throw new BusinessException(403, "仅管理员可上传题库配图");
                }
                if (!ALL_IMAGE_MIMES.contains(detected.mimeType())) {
                    throw new BusinessException(400, "题库配图仅支持 JPG、PNG、WEBP、GIF 格式");
                }
                if (data.length > MAX_BYTES_5MB) {
                    throw new BusinessException(400, "题库配图大小不能超过 5 MB");
                }
                visibility = VISIBILITY_PUBLIC;
            }
            case SCOPE_VENUE_MAP -> {
                if (isGuest || !Roles.ADMIN.equals(normalizedRole)) {
                    throw new BusinessException(403, "仅管理员可上传考场线路图");
                }
                if (!STATIC_IMAGE_MIMES.contains(detected.mimeType())) {
                    throw new BusinessException(400, "考场线路图仅支持 JPG、PNG、WEBP 格式");
                }
                if (data.length > MAX_BYTES_5MB) {
                    throw new BusinessException(400, "考场线路图大小不能超过 5 MB");
                }
                visibility = VISIBILITY_PUBLIC;
            }
            case SCOPE_CHAT_MEDIA -> {
                if (CATEGORY_AUDIO.equals(detected.category())) {
                    if (isGuest) {
                        throw new BusinessException(403, "游客暂不支持发送语音消息");
                    }
                    if (data.length > MAX_BYTES_3MB) {
                        throw new BusinessException(400, "语音消息大小不能超过 3 MB");
                    }
                    if (durationSec == null || durationSec < 1 || durationSec > 60) {
                        throw new BusinessException(400, "语音时长须在 1 至 60 秒之间");
                    }
                    validatedDuration = durationSec;
                } else {
                    if (!ALL_IMAGE_MIMES.contains(detected.mimeType())) {
                        throw new BusinessException(400, "聊天图片仅支持 JPG、PNG、WEBP、GIF 格式");
                    }
                    long maxImg = isGuest ? MAX_BYTES_3MB : MAX_BYTES_5MB;
                    if (data.length > maxImg) {
                        throw new BusinessException(400, isGuest ? "游客聊天图片不能超过 3 MB" : "聊天图片不能超过 5 MB");
                    }
                }
                visibility = VISIBILITY_PRIVATE;
            }
            default -> throw new BusinessException(400, "不支持的文件业务作用域: " + scope);
        }

        int[] dims = CATEGORY_IMAGE.equals(detected.category())
                ? extractDimensions(data, detected.mimeType())
                : new int[]{0, 0};

        return new ValidatedMedia(
                scope,
                visibility,
                detected.category(),
                detected.mimeType(),
                detected.extension(),
                data.length,
                AwsSigV4Signer.sha256Hex(data),
                validatedDuration,
                dims[0] > 0 ? dims[0] : null,
                dims[1] > 0 ? dims[1] : null,
                sanitizeFilename(originalFilename, detected.extension())
        );
    }

    private static boolean looksLikeMarkupOrArchive(byte[] data) {
        // ZIP / JAR / DOCX / XLSX: PK\x03\x04
        if (data.length >= 4 && data[0] == 'P' && data[1] == 'K' && data[2] == 0x03 && data[3] == 0x04) {
            return true;
        }
        // Windows PE / ELF binaries
        if (data.length >= 2 && data[0] == 'M' && data[1] == 'Z') {
            return true;
        }
        if (data.length >= 4 && data[0] == 0x7F && data[1] == 'E' && data[2] == 'L' && data[3] == 'F') {
            return true;
        }
        int headLen = Math.min(data.length, 256);
        String head = new String(data, 0, headLen, StandardCharsets.UTF_8)
                .replace("\uFEFF", "")
                .trim()
                .toLowerCase(Locale.ROOT);
        return head.startsWith("<svg")
                || head.startsWith("<?xml")
                || head.startsWith("<!doctype")
                || head.startsWith("<html")
                || head.startsWith("<script");
    }

    /** 纯字节解析 PNG / GIF 尺寸，零 AWT 依赖以兼容无头容器环境。 */
    private static int[] extractDimensions(byte[] data, String mimeType) {
        if ("image/png".equals(mimeType) && data.length >= 24
                && data[12] == 'I' && data[13] == 'H' && data[14] == 'D' && data[15] == 'R') {
            int w = ((data[16] & 0xFF) << 24) | ((data[17] & 0xFF) << 16)
                    | ((data[18] & 0xFF) << 8) | (data[19] & 0xFF);
            int h = ((data[20] & 0xFF) << 24) | ((data[21] & 0xFF) << 16)
                    | ((data[22] & 0xFF) << 8) | (data[23] & 0xFF);
            if (w > 0 && h > 0 && w <= 20000 && h <= 20000) {
                return new int[]{w, h};
            }
        } else if ("image/gif".equals(mimeType) && data.length >= 10) {
            int w = (data[6] & 0xFF) | ((data[7] & 0xFF) << 8);
            int h = (data[8] & 0xFF) | ((data[9] & 0xFF) << 8);
            if (w > 0 && h > 0 && w <= 20000 && h <= 20000) {
                return new int[]{w, h};
            }
        }
        return new int[]{0, 0};
    }

    private static String sanitizeFilename(String originalFilename, String fallbackExt) {
        if (originalFilename == null || originalFilename.isBlank()) {
            return "file." + fallbackExt;
        }
        String base = originalFilename.replace('\\', '/');
        int slash = base.lastIndexOf('/');
        if (slash >= 0) {
            base = base.substring(slash + 1);
        }
        String cleaned = base.replaceAll("[\\p{Cntrl}<>:\"|?*]", "").trim();
        if (cleaned.isEmpty()) {
            return "file." + fallbackExt;
        }
        return cleaned.length() <= 180 ? cleaned : cleaned.substring(0, 180);
    }
}
