package com.jiakao.ydt.agent.assembly;

import com.jiakao.ydt.agent.graph.model.AgentGraphResult;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;

import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 共享交付物章节清洗、结构归一化与完整性/碎片门禁（SPEC-06 FR-06-02 / §7）。
 *
 * <p>集中承载脱敏、内部标识符可读化、围栏保护的行内章节换行、装饰 emoji 清理、
 * 围栏裸清单识别、元对话识别以及学员末节完整性判定。</p>
 */
public final class ChapterSanitizer {

    public static final String NOT_A_REPORT_REASON = "交付物不是一份报告（只是被围栏包裹的清单/片段）";
    public static final String NOT_A_COMPLETE_REPORT_REASON = "交付物没有写完整（末节缺失或正文未收尾）";

    public static final int FENCED_LIST_MAX_CHARS = 200;
    public static final int NON_DELIVERY_REPLY_MAX_CODE_POINTS = 200;
    public static final int STRUCTURED_CONCISE_MIN_CODE_POINTS = 120;
    public static final int META_REQUEST_MAX_CHARS = 400;

    public static final String STUDENT_FINAL_SECTION_TITLE = RolePresentationProfile.STUDENT_FINAL_SECTION_TITLE;
    private static final String STUDENT_FINAL_SECTION_NAME =
            STUDENT_FINAL_SECTION_TITLE.replaceFirst("^#+\\s*", "");
    private static final String STUDENT_GRAPH_ID = RolePresentationProfile.forStudent().graphId();
    private static final double FINAL_SECTION_TAIL_RATIO = 0.35;

    private static final String DELIVERY_LINE_SEPARATOR = "\n";
    private static final Pattern FENCE_OPENER = Pattern.compile("(`{3,}|~{3,}).*");
    private static final Pattern FENCE_CLOSER = Pattern.compile("(`{3,}|~{3,})\\s*");
    private static final Pattern MARKDOWN_HEADING = Pattern.compile("^(#{1,6})\\s*(.*)$");
    private static final Pattern FINAL_SECTION_HEADING =
            Pattern.compile("^##\\s+" + Pattern.quote(STUDENT_FINAL_SECTION_NAME) + "\\s*$");

    private static final String SENTENCE_FINAL_PUNCTUATION = "。！？";
    private static final String TRAILING_PAIR_SYMBOLS = "）)」』”\"'》】*`";

    private static final List<String> META_REQUEST_MARKERS = List.of(
            "请提供", "请给出", "请告知", "请补充", "请贴出", "请上传",
            "未给出服务端事实", "未提供", "无法准确", "无法判断", "否则无法");

    private static final Map<String, String> DIGEST_PREFIX_LABELS = Map.ofEntries(
            Map.entry("student", "学员数据"),
            Map.entry("wrongbook", "错题本数据"),
            Map.entry("exam", "模拟考试数据"),
            Map.entry("school", "驾校数据"),
            Map.entry("coach", "教练数据"),
            Map.entry("admin", "平台数据"));

    private ChapterSanitizer() {
    }

    /**
     * 交付物清洗：敏感数据脱敏 + 内部标识符可读化 + Markdown 章节结构归一化。
     */
    public static String cleanDelivery(String raw) {
        return normalizeDeliveryStructure(
                readableIdentifiers(RoleAgentSensitiveDataPolicy.redactModelText(raw == null ? "" : raw)));
    }

    /**
     * 将内部 output key / 真实表名 / 5 位以上示例编号替换为可读中文，避免泄密与误导。
     */
    public static String readableIdentifiers(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        String cleaned = text;
        for (Map.Entry<String, String> entry : DIGEST_PREFIX_LABELS.entrySet()) {
            cleaned = cleaned.replaceAll(
                    "`?\\b" + entry.getKey() + "[a-z0-9_]*_?digest\\b`?", entry.getValue());
        }
        cleaned = cleaned.replaceAll("`?\\b[a-z][a-z0-9]*_digest\\b`?", "系统数据");
        cleaned = cleaned.replaceAll("`?\\bknowledge_evidence\\b`?", "题库知识依据");
        cleaned = RoleAgentSensitiveDataPolicy.readableTableNames(cleaned);
        cleaned = cleaned.replaceAll("(?<![\\d.])\\d{5,}(?![\\d.])", "内部编号");
        return cleaned;
    }

    /**
     * 交付物结构归一化（只增删空白与标题装饰/分级，围栏内逐字保留）。
     */
    public static String normalizeDeliveryStructure(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String[] lines = raw.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
        boolean foldHeadingLevels = !usesSectionLevel(lines);
        StringBuilder out = new StringBuilder(raw.length() + 16);
        String fence = "";
        for (String line : lines) {
            if (!fence.isEmpty()) {
                appendLine(out, line);
                if (closesFence(line.strip(), fence) != null) {
                    fence = "";
                }
                continue;
            }
            String opened = opensFence(line.stripLeading());
            if (opened != null) {
                fence = opened;
                appendLine(out, line);
                continue;
            }
            appendLine(out, breakInlinedHeadings(line, foldHeadingLevels));
        }
        return out.toString();
    }

    public static boolean isFencedBareList(String delivery) {
        if (delivery == null) {
            return false;
        }
        String text = delivery.strip();
        if (text.isEmpty() || text.length() > FENCED_LIST_MAX_CHARS) {
            return false;
        }
        if (!text.startsWith("```") || !text.endsWith("```") || text.length() < 8) {
            return false;
        }
        String[] lines = text.substring(3, text.length() - 3).split("\r?\n");
        boolean sawContent = false;
        for (int index = 0; index < lines.length; index++) {
            String line = lines[index].strip();
            if (line.isEmpty() || isFenceLanguageMarker(line, index)) {
                continue;
            }
            if (isTableRow(line)) {
                sawContent = true;
                continue;
            }
            sawContent = true;
            if (line.matches("(?s).*[。！？；!?;].*") || line.contains("：") || line.contains(": ")) {
                return false;
            }
        }
        return sawContent;
    }

    public static boolean isCompleteReport(String delivery) {
        return isCompleteReportWithMinLength(delivery, NON_DELIVERY_REPLY_MAX_CODE_POINTS);
    }

    public static boolean isCompleteStructuredReport(String delivery) {
        return isCompleteReportWithMinLength(delivery, STRUCTURED_CONCISE_MIN_CODE_POINTS);
    }

    private static boolean isCompleteReportWithMinLength(String delivery, int minCodePoints) {
        String text = normalizeDeliveryStructure(delivery).strip();
        if (text.codePointCount(0, text.length()) <= minCodePoints) {
            return false;
        }
        int lastSectionAt = lastSectionHeadingIndex(text);
        if (lastSectionAt < text.length() * FINAL_SECTION_TAIL_RATIO) {
            return false;
        }
        return endsWithSentenceFinalPunctuation(text);
    }

    public static boolean isCompleteReportForGraph(String graphId, String delivery) {
        return !isStudentGraph(graphId) || isCompleteReport(delivery);
    }

    public static boolean isCompleteReportFor(AgentGraphResult run, String delivery) {
        return run == null || isCompleteReportForGraph(run.graphId(), delivery);
    }

    public static boolean isStudentGraph(String graphId) {
        return STUDENT_GRAPH_ID.equals(graphId);
    }

    public static boolean endsWithSentenceFinalPunctuation(String text) {
        String stripped = text == null ? "" : text.strip();
        int index = stripped.length();
        while (index > 0 && TRAILING_PAIR_SYMBOLS.indexOf(stripped.charAt(index - 1)) >= 0) {
            index--;
        }
        return index > 0 && SENTENCE_FINAL_PUNCTUATION.indexOf(stripped.charAt(index - 1)) >= 0;
    }

    public static boolean isNonDeliveryReply(String text) {
        if (text == null || text.isBlank()) {
            return true;
        }
        String normalized = text.strip();
        if (isMetaRequest(normalized)) {
            return true;
        }
        return normalized.codePointCount(0, normalized.length()) <= NON_DELIVERY_REPLY_MAX_CODE_POINTS;
    }

    public static boolean isMetaRequest(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        String normalized = text.strip();
        if (normalized.length() > META_REQUEST_MAX_CHARS) {
            return false;
        }
        for (String marker : META_REQUEST_MARKERS) {
            if (normalized.contains(marker)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isFenceLanguageMarker(String line, int index) {
        return index == 0 && line.matches("[A-Za-z0-9_+-]{1,20}");
    }

    private static boolean isTableRow(String line) {
        return line.startsWith("|") || line.matches("\\|?[\\s:|-]+\\|?");
    }

    private static int lastSectionHeadingIndex(String text) {
        int index = 0;
        int last = -1;
        String fence = "";
        for (String line : text.split("\n", -1)) {
            int length = line.length();
            if (fence.isEmpty()) {
                String opened = opensFence(line.stripLeading());
                if (opened != null) {
                    fence = opened;
                } else if (FINAL_SECTION_HEADING.matcher(line.strip()).matches()) {
                    last = index + (length - line.stripLeading().length());
                }
            } else if (closesFence(line.strip(), fence) != null) {
                fence = "";
            }
            index += length + 1;
        }
        return last;
    }

    private static boolean usesSectionLevel(String[] lines) {
        String fence = "";
        for (String line : lines) {
            if (!fence.isEmpty()) {
                if (closesFence(line.strip(), fence) != null) {
                    fence = "";
                }
                continue;
            }
            String opened = opensFence(line.stripLeading());
            if (opened != null) {
                fence = opened;
                continue;
            }
            String[] heading = splitMarkdownHeading(line.strip());
            if (heading != null && heading[0].length() == 2) {
                return true;
            }
        }
        return false;
    }

    private static String breakInlinedHeadings(String line, boolean foldHeadingLevels) {
        StringBuilder broken = new StringBuilder(line.length() + 16);
        int written = 0;
        int probe = 0;
        while (probe < line.length()) {
            int marker = line.indexOf('#', probe);
            if (marker < 0) {
                break;
            }
            int hashes = hashRun(line, marker);
            if (isInlineHeading(line, marker, hashes)) {
                broken.append(line, written, trimTrailing(line, written, marker))
                        .append(DELIVERY_LINE_SEPARATOR).append(DELIVERY_LINE_SEPARATOR)
                        .append(line, marker, marker + hashes);
                written = marker + hashes;
            }
            probe = marker + hashes;
        }
        broken.append(line, written, line.length());
        return broken.toString().lines()
                .map(segment -> foldHeadingLevels ? foldToSectionLevel(segment) : segment)
                .map(ChapterSanitizer::stripHeadingDecoration)
                .collect(Collectors.joining(DELIVERY_LINE_SEPARATOR));
    }

    private static String stripHeadingDecoration(String line) {
        String content = line.strip();
        String[] heading = splitMarkdownHeading(content);
        if (heading == null) {
            return line;
        }
        int separatorAt = heading[0].length();
        if (separatorAt >= content.length() || !isSeparator(content.charAt(separatorAt))) {
            return line;
        }
        String name = headingName(heading[1]);
        if (name.isEmpty()) {
            return line;
        }
        String indent = line.substring(0, line.length() - line.stripLeading().length());
        return indent + heading[0] + " " + name;
    }

    private static String headingName(String title) {
        int index = 0;
        while (index < title.length()) {
            int before = index;
            while (index < title.length() && isSeparator(title.charAt(index))) {
                index++;
            }
            while (index < title.length() && isDecoration(title.codePointAt(index))) {
                index += Character.charCount(title.codePointAt(index));
            }
            if (index == before) {
                break;
            }
        }
        return title.substring(index);
    }

    private static boolean isSeparator(char character) {
        return Character.isWhitespace(character) || Character.isSpaceChar(character);
    }

    private static boolean isDecoration(int codePoint) {
        if (codePoint == 0x200C || codePoint == 0x200D || codePoint == 0x20E3) {
            return true;
        }
        if (codePoint >= 0xFE00 && codePoint <= 0xFE0F) {
            return true;
        }
        if (codePoint >= 0xE0100 && codePoint <= 0xE01EF) {
            return true;
        }
        if (isTextSymbol(codePoint)) {
            return false;
        }
        int type = Character.getType(codePoint);
        return type == Character.OTHER_SYMBOL || type == Character.MODIFIER_SYMBOL;
    }

    private static boolean isTextSymbol(int codePoint) {
        return codePoint == 0x00A9 || codePoint == 0x00AE || codePoint == 0x00B0
                || (codePoint >= 0x2100 && codePoint <= 0x214F);
    }

    private static boolean isInlineHeading(String line, int marker, int hashes) {
        return marker > 0 && hashes >= 2 && hashes <= 6
                && (marker + hashes >= line.length()
                    || Character.isWhitespace(line.charAt(marker + hashes)));
    }

    private static int hashRun(String line, int from) {
        int hashes = 0;
        while (from + hashes < line.length() && line.charAt(from + hashes) == '#') {
            hashes++;
        }
        return hashes;
    }

    private static int trimTrailing(String line, int from, int to) {
        int end = to;
        while (end > from && Character.isWhitespace(line.charAt(end - 1))) {
            end--;
        }
        return end;
    }

    private static String foldToSectionLevel(String line) {
        String[] heading = splitMarkdownHeading(line.strip());
        return heading == null ? line : "## " + heading[1];
    }

    private static String[] splitMarkdownHeading(String line) {
        Matcher heading = MARKDOWN_HEADING.matcher(line);
        if (!heading.matches()) {
            return null;
        }
        String text = heading.group(2).strip();
        return text.isEmpty() ? null : new String[]{heading.group(1), text};
    }

    private static String opensFence(String line) {
        Matcher opener = FENCE_OPENER.matcher(line);
        return opener.matches() ? opener.group(1).substring(0, 1) : null;
    }

    private static String closesFence(String line, String fence) {
        Matcher closer = FENCE_CLOSER.matcher(line);
        return closer.matches() && closer.group(1).startsWith(fence) ? line : null;
    }

    private static void appendLine(StringBuilder out, String line) {
        if (out.length() > 0) {
            out.append(DELIVERY_LINE_SEPARATOR);
        }
        out.append(line);
    }
}
