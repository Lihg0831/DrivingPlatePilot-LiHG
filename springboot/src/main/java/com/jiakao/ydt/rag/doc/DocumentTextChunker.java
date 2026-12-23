package com.jiakao.ydt.rag.doc;

import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.RagProperties;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;

/**
 * Structure-aware sliding-window text chunker preserving headings, paragraph breaks,
 * and Chinese/English sentence boundaries while enforcing Milvus and memory caps.
 */
@Component
public class DocumentTextChunker {

    private static final int MIN_CHUNK_SIZE = 50;
    private static final int MAX_CHUNK_SIZE = 4000;

    private final RagProperties ragProperties;

    public DocumentTextChunker(RagProperties ragProperties) {
        this.ragProperties = Objects.requireNonNull(ragProperties, "ragProperties");
    }

    public List<DocumentChunkDraft> chunk(ParsedDocument parsed, Integer requestedMaxSize, Integer requestedOverlap) {
        if (parsed == null || parsed.sections().isEmpty()) {
            throw new BusinessException("文档无可分块的正文内容");
        }
        int defaultSize = ragProperties.getDocument().getChunk().getMaxSize();
        int defaultOverlap = ragProperties.getDocument().getChunk().getOverlap();

        int maxSize = requestedMaxSize == null ? defaultSize : requestedMaxSize;
        int overlap = requestedOverlap == null ? defaultOverlap : requestedOverlap;
        int contentMaxLen = Math.max(MIN_CHUNK_SIZE, ragProperties.getContentMaxLength());

        if (maxSize < MIN_CHUNK_SIZE || maxSize > Math.min(MAX_CHUNK_SIZE, contentMaxLen)) {
            throw new BusinessException("分块大小需在 " + MIN_CHUNK_SIZE + " 到 "
                    + Math.min(MAX_CHUNK_SIZE, contentMaxLen) + " 字符之间");
        }
        if (overlap < 0 || overlap >= maxSize) {
            throw new BusinessException("分块重叠字数必须大于等于 0 且小于分块大小");
        }

        int maxChunks = Math.max(1, ragProperties.getDocument().getMaxChunksPerDoc());
        List<DocumentChunkDraft> result = new ArrayList<>();

        for (ParsedDocument.Section section : parsed.sections()) {
            if (section == null || section.text().isBlank()) {
                continue;
            }
            List<String> pieces = splitSection(section.text(), maxSize, overlap);
            for (String piece : pieces) {
                String trimmed = piece.trim();
                if (trimmed.isEmpty()) {
                    continue;
                }
                if (result.size() >= maxChunks) {
                    throw new BusinessException("文档切片数超过上限（最多 " + maxChunks + " 片），请增大分块大小或拆分文档");
                }
                result.add(new DocumentChunkDraft(
                        result.size(),
                        section.heading(),
                        trimmed,
                        trimmed.length(),
                        sha256(trimmed)));
            }
        }

        if (result.isEmpty()) {
            throw new BusinessException("文档未能生成有效知识切片");
        }
        return List.copyOf(result);
    }

    private List<String> splitSection(String text, int maxSize, int overlap) {
        String normalized = text.replaceAll("\\n{3,}", "\n\n").trim();
        if (normalized.length() <= maxSize) {
            return List.of(normalized);
        }

        List<String> chunks = new ArrayList<>();
        int start = 0;
        int len = normalized.length();
        while (start < len) {
            int maxEnd = Math.min(len, start + maxSize);
            int end = maxEnd;
            if (maxEnd < len) {
                end = findNaturalBreak(normalized, start, maxEnd);
            }
            String chunk = normalized.substring(start, end).trim();
            if (!chunk.isEmpty()) {
                chunks.add(chunk);
            }
            if (end >= len) {
                break;
            }
            int nextStart = overlap > 0 ? Math.max(start + 1, end - overlap) : end;
            // Avoid landing in the middle of whitespace at overlap start
            while (nextStart < len && Character.isWhitespace(normalized.charAt(nextStart))) {
                nextStart++;
            }
            if (nextStart <= start) {
                nextStart = end;
            }
            start = nextStart;
        }
        return chunks;
    }

    private int findNaturalBreak(String text, int start, int maxEnd) {
        int minAcceptable = start + Math.max(1, (maxEnd - start) / 2);

        // 1. Prefer paragraph break
        int paraBreak = text.lastIndexOf("\n\n", maxEnd);
        if (paraBreak >= minAcceptable) {
            return paraBreak + 2;
        }
        // 2. Line break
        int lineBreak = text.lastIndexOf('\n', maxEnd - 1);
        if (lineBreak >= minAcceptable) {
            return lineBreak + 1;
        }
        // 3. Chinese or English sentence terminator
        for (int i = maxEnd - 1; i >= minAcceptable; i--) {
            char ch = text.charAt(i);
            if (ch == '。' || ch == '！' || ch == '？' || ch == '；' || ch == '.' || ch == '!' || ch == '?') {
                return i + 1;
            }
        }
        // 4. Comma / space fallback
        for (int i = maxEnd - 1; i >= minAcceptable; i--) {
            char ch = text.charAt(i);
            if (ch == '，' || ch == ',' || ch == '、' || ch == ' ') {
                return i + 1;
            }
        }
        return maxEnd;
    }

    private static String sha256(String content) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(content.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
