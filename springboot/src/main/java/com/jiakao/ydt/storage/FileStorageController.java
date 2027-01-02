package com.jiakao.ydt.storage;

import com.jiakao.ydt.chat.model.ChatIdentity;
import com.jiakao.ydt.chat.service.ChatIdentityResolver;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.security.SecurityUtils;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;

/**
 * 统一文件上传、公私短时签名流式读取（支持 HTTP {@code Range} 206）与删除端点（包 2 §3.2）。
 */
@RestController
@RequestMapping("/files")
@RequiredArgsConstructor
public class FileStorageController {

    private static final String CACHE_PUBLIC = "public, max-age=86400";
    private static final String CACHE_PRIVATE = "private, no-store";

    private final MediaStorageService mediaStorageService;
    private final ChatIdentityResolver chatIdentityResolver;

    @PostMapping("/upload")
    public R<MediaUploadVO> upload(
            @RequestParam("file") MultipartFile file,
            @RequestParam("scope") String scope,
            @RequestParam(value = "durationSec", required = false) Integer durationSec,
            HttpServletRequest request) {
        ChatIdentity actor = chatIdentityResolver.resolveRequired(request);
        return R.ok(mediaStorageService.uploadForActor(actor, file, scope, durationSec, request));
    }

    @PostMapping("/upload/onboarding")
    public R<MediaUploadVO> uploadOnboarding(
            @RequestParam("file") MultipartFile file,
            HttpServletRequest request) {
        return R.ok(mediaStorageService.uploadForOnboarding(file, request));
    }

    @GetMapping("/public/{fileId}")
    public ResponseEntity<byte[]> getPublicFile(
            @PathVariable Long fileId,
            @RequestHeader(value = HttpHeaders.RANGE, required = false) String rangeHeader) {
        StoredObjectData data = mediaStorageService.loadPublicContent(fileId);
        if (data == null) {
            return ResponseEntity.notFound().build();
        }
        return buildBinaryResponse(data, CACHE_PUBLIC, rangeHeader);
    }

    @GetMapping("/private/{fileId}")
    public ResponseEntity<byte[]> getPrivateFile(
            @PathVariable Long fileId,
            @RequestParam("exp") long exp,
            @RequestParam("sig") String sig,
            @RequestParam(value = "msgId", required = false) Long msgId,
            @RequestHeader(value = HttpHeaders.RANGE, required = false) String rangeHeader) {
        MediaStorageService.PrivateFilePayload payload;
        try {
            payload = mediaStorageService.loadPrivateFile(fileId, msgId, exp, sig);
        } catch (BusinessException ex) {
            if (ex.getCode() == 401) {
                return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
            }
            if (ex.getCode() == 403) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
            }
            if (ex.getCode() == 404) {
                return ResponseEntity.notFound().build();
            }
            throw ex;
        }
        if (payload == null || payload.data() == null) {
            return ResponseEntity.notFound().build();
        }
        return buildBinaryResponse(payload.data(), CACHE_PRIVATE, rangeHeader,
                payload.attachment(), payload.originalFilename());
    }

    @PreAuthorize("isAuthenticated()")
    @GetMapping("/{fileId}/signed-url")
    public R<Map<String, Object>> refreshSignedUrl(@PathVariable Long fileId) {
        String url = mediaStorageService.refreshSignedUrl(SecurityUtils.requireUser(), fileId);
        return R.ok(Map.of("fileId", fileId, "url", url));
    }

    @PreAuthorize("isAuthenticated()")
    @DeleteMapping("/{fileId}")
    public R<Void> deleteFile(@PathVariable Long fileId) {
        mediaStorageService.deleteFile(SecurityUtils.requireUser(), fileId);
        return R.ok();
    }

    private ResponseEntity<byte[]> buildBinaryResponse(StoredObjectData data, String cacheControl, String rangeHeader) {
        return buildBinaryResponse(data, cacheControl, rangeHeader, false, null);
    }

    private ResponseEntity<byte[]> buildBinaryResponse(
            StoredObjectData data,
            String cacheControl,
            String rangeHeader,
            boolean attachment,
            String attachmentFilename) {
        byte[] content = data.content() == null ? new byte[0] : data.content();
        int total = content.length;
        MediaType mediaType = parseMediaTypeSafe(data.contentType());

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(mediaType);
        headers.set(HttpHeaders.CACHE_CONTROL, cacheControl);
        headers.set("X-Content-Type-Options", "nosniff");
        if (attachment) {
            String safeName = (attachmentFilename == null || attachmentFilename.isBlank())
                    ? "personal-data-export.zip"
                    : attachmentFilename;
            headers.setContentDisposition(ContentDisposition.attachment()
                    .filename(safeName, StandardCharsets.UTF_8)
                    .build());
        } else {
            headers.set(HttpHeaders.CONTENT_DISPOSITION, "inline");
        }
        headers.set(HttpHeaders.ACCEPT_RANGES, "bytes");

        if (rangeHeader == null || rangeHeader.isBlank() || !rangeHeader.startsWith("bytes=")) {
            headers.setContentLength(total);
            return new ResponseEntity<>(content, headers, HttpStatus.OK);
        }

        if (total == 0) {
            headers.set(HttpHeaders.CONTENT_RANGE, "bytes */0");
            return new ResponseEntity<>(headers, HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE);
        }

        long[] parsed = parseSingleByteRange(rangeHeader, total);
        if (parsed == null) {
            headers.set(HttpHeaders.CONTENT_RANGE, "bytes */" + total);
            return new ResponseEntity<>(headers, HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE);
        }

        int start = (int) parsed[0];
        int end = (int) parsed[1];
        byte[] slice = Arrays.copyOfRange(content, start, end + 1);
        headers.set(HttpHeaders.CONTENT_RANGE, "bytes " + start + "-" + end + "/" + total);
        headers.setContentLength(slice.length);
        return new ResponseEntity<>(slice, headers, HttpStatus.PARTIAL_CONTENT);
    }

    private static long[] parseSingleByteRange(String rangeHeader, int total) {
        String spec = rangeHeader.substring("bytes=".length()).trim();
        int comma = spec.indexOf(',');
        if (comma >= 0) {
            spec = spec.substring(0, comma).trim();
        }
        int dash = spec.indexOf('-');
        if (dash < 0) {
            return null;
        }
        String startPart = spec.substring(0, dash).trim();
        String endPart = spec.substring(dash + 1).trim();
        try {
            long start;
            long end;
            if (startPart.isEmpty()) {
                long suffix = Long.parseLong(endPart);
                if (suffix <= 0) {
                    return null;
                }
                start = Math.max(0L, total - suffix);
                end = total - 1L;
            } else {
                start = Long.parseLong(startPart);
                end = endPart.isEmpty() ? total - 1L : Long.parseLong(endPart);
            }
            if (start < 0 || start >= total || end < start) {
                return null;
            }
            end = Math.min(end, total - 1L);
            return new long[]{start, end};
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static MediaType parseMediaTypeSafe(String raw) {
        try {
            return (raw == null || raw.isBlank()) ? MediaType.APPLICATION_OCTET_STREAM : MediaType.parseMediaType(raw);
        } catch (IllegalArgumentException ex) {
            return MediaType.APPLICATION_OCTET_STREAM;
        }
    }
}
