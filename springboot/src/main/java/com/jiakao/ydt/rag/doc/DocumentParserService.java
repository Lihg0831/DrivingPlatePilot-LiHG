package com.jiakao.ydt.rag.doc;

import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.RagProperties;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Validates and extracts structured plain text from PDF, DOCX, Markdown, and TXT files.
 * Enforces file size, magic bytes, Zip Bomb protection, and memory-safe extracted character limits.
 */
@Service
public class DocumentParserService {

    private static final Pattern MD_HEADING = Pattern.compile("^(#{1,6})\\s+(.+?)\\s*#*$");
    private static final int MAX_HEADING_CHARS = 240;

    private final RagProperties ragProperties;

    public DocumentParserService(RagProperties ragProperties) {
        this.ragProperties = Objects.requireNonNull(ragProperties, "ragProperties");
    }

    public ParsedDocument parse(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BusinessException("请选择要上传的文档文件");
        }
        int maxMb = Math.max(1, ragProperties.getDocument().getMaxFileSizeMb());
        long maxBytes = maxMb * 1024L * 1024L;
        if (file.getSize() > maxBytes) {
            throw new BusinessException("文档文件大小不能超过 " + maxMb + "MB");
        }

        String fileName = file.getOriginalFilename() == null ? "" : file.getOriginalFilename().trim();
        String fileType = resolveFileType(fileName);
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException ex) {
            throw new BusinessException("读取上传文件失败，请重试");
        }
        if (bytes.length == 0) {
            throw new BusinessException("上传文件内容为空");
        }
        if (bytes.length > maxBytes) {
            throw new BusinessException("文档文件大小不能超过 " + maxMb + "MB");
        }

        String sha256 = sha256(bytes);
        int maxChars = Math.max(1000, ragProperties.getDocument().getMaxExtractedChars());

        List<ParsedDocument.Section> sections = switch (fileType) {
            case "PDF" -> parsePdf(bytes, maxChars);
            case "DOCX" -> parseDocx(bytes, maxChars);
            case "MD" -> parseMarkdown(bytes, maxChars);
            case "TXT" -> parseTxt(bytes, maxChars);
            default -> throw new BusinessException("仅支持 .pdf、.docx、.md 或 .txt 文档");
        };

        if (sections.isEmpty()) {
            throw new BusinessException("未能从文档中提取有效文本内容");
        }
        return new ParsedDocument(fileType, sha256, sections);
    }

    private String resolveFileType(String fileName) {
        String lower = fileName.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".pdf")) {
            return "PDF";
        }
        if (lower.endsWith(".docx")) {
            return "DOCX";
        }
        if (lower.endsWith(".md") || lower.endsWith(".markdown")) {
            return "MD";
        }
        if (lower.endsWith(".txt")) {
            return "TXT";
        }
        throw new BusinessException("仅支持上传 .pdf、.docx、.md 或 .txt 格式文档");
    }

    private List<ParsedDocument.Section> parsePdf(byte[] bytes, int maxChars) {
        if (bytes.length < 5
                || bytes[0] != '%' || bytes[1] != 'P' || bytes[2] != 'D' || bytes[3] != 'F' || bytes[4] != '-') {
            throw new BusinessException("文件内容不是有效的 PDF 文档");
        }
        List<ParsedDocument.Section> sections = new ArrayList<>();
        int totalChars = 0;
        try (PDDocument document = Loader.loadPDF(bytes)) {
            if (document.isEncrypted()) {
                throw new BusinessException("暂不支持加密或受密码保护的 PDF 文档");
            }
            int pageCount = document.getNumberOfPages();
            PDFTextStripper stripper = new PDFTextStripper();
            for (int page = 1; page <= pageCount; page++) {
                stripper.setStartPage(page);
                stripper.setEndPage(page);
                String text = normalizeLineEndings(stripper.getText(document)).trim();
                if (text.isEmpty()) {
                    continue;
                }
                totalChars += text.length();
                if (totalChars > maxChars) {
                    throw new BusinessException("文档提取文本超过上限（" + maxChars + " 字符），请拆分后上传");
                }
                sections.add(new ParsedDocument.Section("第 " + page + " 页", text));
            }
        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new BusinessException("PDF 文档解析失败：文件可能已损坏或格式不受支持");
        }
        if (sections.isEmpty()) {
            throw new BusinessException("未从 PDF 提取到可读文本（可能为纯图片扫描件，当前暂不支持本地 OCR）");
        }
        return sections;
    }

    private List<ParsedDocument.Section> parseDocx(byte[] bytes, int maxChars) {
        if (bytes.length < 4 || bytes[0] != 'P' || bytes[1] != 'K' || bytes[2] != 0x03 || bytes[3] != 0x04) {
            throw new BusinessException("文件内容不是有效的 DOCX 文档");
        }
        ZipSecureFile.setMinInflateRatio(0.01d);
        ZipSecureFile.setMaxEntrySize(50L * 1024L * 1024L);

        List<ParsedDocument.Section> sections = new ArrayList<>();
        String currentHeading = "正文";
        StringBuilder buffer = new StringBuilder();
        int totalChars = 0;

        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(bytes))) {
            for (IBodyElement element : doc.getBodyElements()) {
                if (element instanceof XWPFParagraph paragraph) {
                    String text = normalizeLineEndings(paragraph.getText()).trim();
                    if (text.isEmpty()) {
                        continue;
                    }
                    String style = paragraph.getStyle();
                    boolean isHeading = style != null
                            && (style.toLowerCase(Locale.ROOT).startsWith("heading")
                            || style.contains("标题"));
                    if (isHeading && text.length() <= MAX_HEADING_CHARS) {
                        flushSection(sections, currentHeading, buffer);
                        currentHeading = clampHeading(text);
                    } else {
                        totalChars += text.length();
                        if (totalChars > maxChars) {
                            throw new BusinessException("文档提取文本超过上限（" + maxChars + " 字符），请拆分后上传");
                        }
                        if (buffer.length() > 0) {
                            buffer.append('\n');
                        }
                        buffer.append(text);
                    }
                } else if (element instanceof XWPFTable table) {
                    StringBuilder tableText = new StringBuilder();
                    for (XWPFTableRow row : table.getRows()) {
                        List<String> cells = new ArrayList<>();
                        for (XWPFTableCell cell : row.getTableCells()) {
                            String cellText = normalizeLineEndings(cell.getText()).replace('\n', ' ').trim();
                            if (!cellText.isEmpty()) {
                                cells.add(cellText);
                            }
                        }
                        if (!cells.isEmpty()) {
                            if (tableText.length() > 0) {
                                tableText.append('\n');
                            }
                            tableText.append(String.join(" | ", cells));
                        }
                    }
                    if (tableText.length() > 0) {
                        totalChars += tableText.length();
                        if (totalChars > maxChars) {
                            throw new BusinessException("文档提取文本超过上限（" + maxChars + " 字符），请拆分后上传");
                        }
                        if (buffer.length() > 0) {
                            buffer.append('\n');
                        }
                        buffer.append(tableText);
                    }
                }
            }
            flushSection(sections, currentHeading, buffer);
        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new BusinessException("DOCX 文档解析失败：文件可能已损坏或包含不安全压缩结构");
        }
        if (sections.isEmpty()) {
            throw new BusinessException("DOCX 文档中未检测到有效文本内容");
        }
        return sections;
    }

    private List<ParsedDocument.Section> parseMarkdown(byte[] bytes, int maxChars) {
        String raw = decodeUtf8Text(bytes, maxChars);
        List<ParsedDocument.Section> sections = new ArrayList<>();
        String currentHeading = "正文";
        StringBuilder buffer = new StringBuilder();

        for (String line : raw.split("\n", -1)) {
            Matcher matcher = MD_HEADING.matcher(line.trim());
            if (matcher.matches()) {
                flushSection(sections, currentHeading, buffer);
                currentHeading = clampHeading(matcher.group(2).trim());
            } else {
                if (buffer.length() > 0) {
                    buffer.append('\n');
                }
                buffer.append(line);
            }
        }
        flushSection(sections, currentHeading, buffer);
        if (sections.isEmpty() && !raw.isBlank()) {
            sections.add(new ParsedDocument.Section("正文", raw.trim()));
        }
        return sections;
    }

    private List<ParsedDocument.Section> parseTxt(byte[] bytes, int maxChars) {
        String raw = decodeUtf8Text(bytes, maxChars).trim();
        if (raw.isEmpty()) {
            throw new BusinessException("文本文档内容为空");
        }
        return List.of(new ParsedDocument.Section("正文", raw));
    }

    private String decodeUtf8Text(byte[] bytes, int maxChars) {
        for (byte b : bytes) {
            if (b == 0) {
                throw new BusinessException("文本文档包含非法二进制内容，请上传纯文本 UTF-8 文件");
            }
        }
        String text = new String(bytes, StandardCharsets.UTF_8);
        if (!text.isEmpty() && text.charAt(0) == '\uFEFF') {
            text = text.substring(1);
        }
        text = normalizeLineEndings(text);
        if (text.length() > maxChars) {
            throw new BusinessException("文档文本长度超过上限（" + maxChars + " 字符），请拆分后上传");
        }
        return text;
    }

    private static void flushSection(
            List<ParsedDocument.Section> sections,
            String heading,
            StringBuilder buffer) {
        String content = buffer.toString().trim();
        if (!content.isEmpty()) {
            sections.add(new ParsedDocument.Section(heading, content));
        }
        buffer.setLength(0);
    }

    private static String normalizeLineEndings(String text) {
        if (text == null) {
            return "";
        }
        return text.replace("\r\n", "\n").replace('\r', '\n');
    }

    private static String clampHeading(String heading) {
        if (heading == null || heading.isBlank()) {
            return "正文";
        }
        String trimmed = heading.trim();
        return trimmed.length() <= MAX_HEADING_CHARS ? trimmed : trimmed.substring(0, MAX_HEADING_CHARS);
    }

    static String sha256(byte[] bytes) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
