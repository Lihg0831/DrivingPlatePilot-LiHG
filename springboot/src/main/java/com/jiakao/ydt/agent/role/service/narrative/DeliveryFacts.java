package com.jiakao.ydt.agent.role.service.narrative;

import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import com.jiakao.ydt.agent.role.service.RoleAgentNarrativeVerifier;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 交付物校验所需的服务端事实索引、数字/状态/人名抽取与结构剥离工具（T6-4）。
 */
final class DeliveryFacts {

    static final Pattern TOKEN = Pattern.compile(
            "[\\p{IsHan}]+|[A-Za-z][A-Za-z0-9_-]*|\\d{1,3}(?:,\\d{3})+(?:\\.\\d+)?%?|[+-]?\\d+(?:\\.\\d+)?%?");
    static final Pattern NUMBER = Pattern.compile(
            "[+-]?\\d{1,3}(?:,\\d{3})+(?:\\.\\d+)?%?|[+-]?\\d+(?:\\.\\d+)?%?");
    static final Pattern SUBJECT = Pattern.compile("科目[一二三四1-4]");

    static final String EMPTY_RESULT_ZERO = "0";

    static final Set<String> STATUS_WORDS = Set.of(
            "pending", "submitted", "approved", "rejected", "completed", "failed", "active", "inactive",
            "success", "succeeded", "degraded", "running", "待处理", "已提交", "已批准", "已完成",
            "失败", "正常", "异常", "未通过");

    static final Set<String> SAFE_WORDS = Set.of(
            "当前", "范围", "有", "无", "暂无", "数据", "事实", "记录", "事项", "分析", "需要", "优先", "关注",
            "建议", "根据", "基于", "情况", "保持", "常规", "观察", "复核", "人工", "核查", "相关", "近期",
            "安排", "补充", "信息", "完整", "部分", "降级", "知识", "考试", "准备", "风险", "培训", "预约",
            "报考", "学员", "教练", "驾校", "平台", "运营", "题库", "证据", "数量", "趋势", "类别", "状态",
            "名", "条", "项", "个", "人", "未", "已", "为", "是", "的", "和", "与", "但", "未发现", "达到",
            "阈值", "项分析事项", "需要优先关注", "没有", "足够", "可用");

    static final Set<String> RISK_WORDS = Set.of(
            "风险", "高风险", "中风险", "低风险", "优先", "关注", "弱", "弱分数",
            "低分", "错题", "未通过", "缺失", "不足", "异常", "停滞", "未绑定");

    private static final Set<String> EXTRA_BUSINESS_COMPOUNDS = Set.of(
            "备考", "基础", "目标", "目前", "提分", "冲刺", "复习", "巩固", "刷题", "模拟",
            "要求", "进度", "习惯", "错题", "成绩", "考期", "节奏", "训练", "实操", "理论",
            "阶段", "档案", "本人", "自身", "日常", "整体", "重点", "薄弱", "名下", "在训",
            "结业", "复考", "挂科", "评价", "反馈", "带教", "排期", "表现", "水平", "人数",
            "比例", "名单", "群体", "能力", "心态", "时间", "计划", "方案", "练习", "学习",
            "通过", "未过", "达标", "停滞", "预警", "提醒",
            "团队", "队伍", "师资", "评分", "星级", "差评", "好评", "负荷", "负载", "排班",
            "分配", "督导", "整改", "质量", "管理", "工作", "沟通", "出勤", "考勤", "数量",
            "规模", "个人", "指导", "辅导", "教学", "考核", "考评", "培训", "签到", "履职",
            "服务", "口碑", "生源", "分布", "对比", "汇总", "状态", "情况", "问题", "短板",
            "瓶颈", "隐患", "进展", "推进", "练车", "约考", "报考", "考试", "补考", "实考",
            "模考", "学时", "投诉", "满意", "回访", "跟进", "分类", "分层", "分组", "绑定",
            "滞留", "流失", "活跃", "新人", "新手", "在籍", "在册", "结构", "占比", "总数",
            "姓名", "运营", "内部", "层面", "课程", "入驻", "审批", "审核", "排行", "排名",
            "资源", "统计", "范围", "平台", "机构", "主体", "账号", "台账", "全体", "全部",
            "各科", "同科", "单科", "临考", "考前", "考后", "近期", "本周", "本月", "后续",
            "诊断", "多维", "画像", "定位", "拆解", "综述", "总览", "概况", "明细", "清单",
            "列表", "报告", "措施", "指引", "帮扶", "培育", "约车", "合格",
            "报名", "约课", "退费", "排课", "在职");

    private static final Set<String> NAME_COMPOUND_WORDS = buildNameCompoundWords();

    private static Set<String> buildNameCompoundWords() {
        Set<String> compounds = new HashSet<>(SAFE_WORDS);
        compounds.addAll(RISK_WORDS);
        compounds.addAll(EXTRA_BUSINESS_COMPOUNDS);
        return Set.copyOf(compounds);
    }

    private static final Pattern STATUS_ASCII = Pattern.compile(
            "(?<![A-Za-z])(pending|submitted|approved|rejected|completed|failed|active|inactive"
                    + "|success|succeeded|degraded|running)(?![A-Za-z])",
            Pattern.CASE_INSENSITIVE);

    private static final List<String> NAME_PREFIXES = List.of(
            "学员", "教练", "老师", "家长", "校长", "驾校");

    private static final Set<String> STRUCTURAL_HEADERS = Set.of(
            "序号", "编号", "序", "no", "no.", "index", "#");

    private static final Pattern DATE_LITERAL = Pattern.compile(
            "\\d{4}\\s*[-/年]\\s*\\d{1,2}\\s*[-/月]\\s*\\d{1,2}\\s*日?"
                    + "(?:T\\s*\\d{1,2}\\s*:\\s*\\d{2}(?:\\s*:\\s*\\d{2})?(?:\\.\\d+)?)?"
                    + "|\\d{4}\\s*[-/年]\\s*\\d{1,2}\\s*月?");
    private static final Pattern DATE_TIME_SUFFIX = Pattern.compile(
            "\\s\\d{1,2}\\s*:\\s*\\d{2}(?:\\s*:\\s*\\d{2})?(?:\\.\\d+)?");
    private static final Pattern ISO_TIME_TOKEN = Pattern.compile(
            "T\\s*\\d{1,2}\\s*:\\s*\\d{2}(?:\\s*:\\s*\\d{2})?(?:\\.\\d+)?");
    private static final Pattern CLAUSE_REFERENCE = Pattern.compile(
            "第\\s*\\d+(?:\\.\\d+)?\\s*[条款项章节]");
    private static final Pattern SHORT_MONTH_DAY = Pattern.compile(
            "(?<!\\d)(?:0?[1-9]|1[0-2])\\s*月\\s*(?:0?[1-9]|[12]\\d|3[01])\\s*日?"
                    + "|(?<!\\d)(?:0?[1-9]|1[0-2])-(?:0?[1-9]|[12]\\d|3[01])(?!\\d)");
    private static final Pattern ORDINAL_UNIT = Pattern.compile(
            "第\\s*\\d{1,2}\\s*[阶段步天次轮遍套组节章项条类级周]");
    private static final Pattern STRUCTURAL_META_COUNT = Pattern.compile(
            "(?<!\\d)[1-9]\\s*(?:大|类|级|个)(?:维度|层面|方向|模块|章节|板块|步骤|阶段|方面|重点|治理章节|风险(?:分级|分层|等级)?)");
    private static final Pattern STRUCTURAL_ROUND = Pattern.compile(
            "(?<!\\d)[1-3]\\s*轮(?:编排|合成|校验|复盘|巡检|跟进|复练|谈话|结构化|作者|只读)");
    private static final Pattern TOP_K_RANK = Pattern.compile(
            "(?i)(?<![A-Za-z])top\\s*[1-9]\\b");
    private static final Pattern CONSECUTIVE_SMALL = Pattern.compile(
            "连续\\s*[1-5]\\s*[次天遍轮]");
    private static final Pattern STUBBORN_THRESHOLD = Pattern.compile(
            "错\\s*2\\s*次(?:及以上|以上)?");
    private static final Pattern ANALYSIS_WINDOW = Pattern.compile(
            "(?:近|最近|过去)\\s*(\\d{1,4})\\s*[天日]");
    private static final Pattern RANGE_HYPHEN = Pattern.compile("(?<=\\d)-(?=\\d)");

    private static final String NAME_MEASURE_WORDS = "次人题分条项名位个天月年周节门张份";
    private static final String NAME_LABEL_DELIMITERS = "（(：:";
    private static final List<String> NAME_FIELD_LABELS = List.of(
            "姓名", "名称", "编号", "学号", "账号", "电话", "手机", "年龄", "性别");

    private static final String UNVERIFIABLE_IDENTITY = "unverifiable";

    private final Map<String, Set<String>> numbersByName;
    private final Map<String, Set<String>> identitiesByName;
    private final Map<String, Pattern> unknownNamePatterns;
    private final Set<String> allNumbers;
    private final Set<String> cohortNumbers;
    private final Set<String> knowledgeNumbers;
    private final Set<String> planBudgetNumbers;
    private final Set<String> knownNames;
    private final List<RoleAgentNarrativeVerifier.FactPair> factPairs;

    private DeliveryFacts(Map<String, Set<String>> numbersByName,
                          Map<String, Set<String>> identitiesByName,
                          Map<String, Pattern> unknownNamePatterns,
                          Set<String> allNumbers,
                          Set<String> cohortNumbers,
                          Set<String> knowledgeNumbers,
                          Set<String> planBudgetNumbers,
                          Set<String> knownNames,
                          List<RoleAgentNarrativeVerifier.FactPair> factPairs) {
        this.numbersByName = numbersByName;
        this.identitiesByName = identitiesByName;
        this.unknownNamePatterns = unknownNamePatterns;
        this.allNumbers = allNumbers;
        this.cohortNumbers = cohortNumbers;
        this.knowledgeNumbers = knowledgeNumbers == null ? Set.of() : Set.copyOf(knowledgeNumbers);
        this.planBudgetNumbers = planBudgetNumbers == null ? Set.of() : Set.copyOf(planBudgetNumbers);
        this.knownNames = knownNames;
        this.factPairs = factPairs == null ? List.of() : List.copyOf(factPairs);
    }

    static DeliveryFacts of(List<FactLevelClaimRule.FactRow> rows,
                            RoleAgentNarrativeVerifier.KnowledgeEvidence knowledgeEvidence,
                            Set<String> cohortNumbers,
                            List<RoleAgentNarrativeVerifier.FactPair> factPairs) {
        return of(rows, knowledgeEvidence, cohortNumbers, factPairs, Set.of());
    }

    static DeliveryFacts of(List<FactLevelClaimRule.FactRow> rows,
                            RoleAgentNarrativeVerifier.KnowledgeEvidence knowledgeEvidence,
                            Set<String> cohortNumbers,
                            List<RoleAgentNarrativeVerifier.FactPair> factPairs,
                            Set<String> planBudgetNumbers) {
        Map<String, Set<String>> numbersByName = new LinkedHashMap<>();
        Map<String, Set<String>> identitiesByName = new LinkedHashMap<>();
        Map<String, Integer> suffixLengths = new LinkedHashMap<>();
        Set<String> allNumbers = new LinkedHashSet<>();
        Set<String> knownNames = new LinkedHashSet<>();
        for (FactLevelClaimRule.FactRow row : rows) {
            String name = normalizeName(row.displayName());
            if (name.isEmpty()) {
                continue;
            }
            knownNames.add(name);
            numbersByName.computeIfAbsent(name, key -> new LinkedHashSet<>())
                    .addAll(numbersOf(row));
            allNumbers.addAll(numbersOf(row));
            identitiesByName.computeIfAbsent(name, key -> new LinkedHashSet<>())
                    .add(row.stableId() == null
                            ? UNVERIFIABLE_IDENTITY
                            : "id:" + row.stableId());
            suffixLengths.merge(name, suffixLengthOf(row.displayName()), Math::max);
        }
        Set<String> knowledgeNumbers = new LinkedHashSet<>();
        if (knowledgeEvidence != null) {
            for (String citation : knowledgeEvidence.citations()) {
                Set<String> extracted = numbersIn(citation == null ? "" : citation, null);
                allNumbers.addAll(extracted);
                knowledgeNumbers.addAll(extracted);
            }
        }
        return new DeliveryFacts(numbersByName, identitiesByName,
                unknownNamePatterns(suffixLengths), allNumbers,
                cohortNumbers == null ? Set.of() : Set.copyOf(cohortNumbers),
                knowledgeNumbers,
                normalizeNumberSet(planBudgetNumbers), knownNames, factPairs);
    }

    List<RoleAgentNarrativeVerifier.FactPair> factPairs() {
        return factPairs;
    }

    Set<String> knownNamesIn(String text) {
        Set<String> found = new LinkedHashSet<>();
        String normalized = text.toLowerCase(Locale.ROOT);
        for (String name : knownNames) {
            if (normalized.contains(name)) {
                found.add(name);
            }
        }
        return found;
    }

    Set<String> englishStatusesIn(String text) {
        Set<String> found = new LinkedHashSet<>();
        Matcher matcher = STATUS_ASCII.matcher(text);
        while (matcher.find()) {
            found.add(matcher.group().toLowerCase(Locale.ROOT));
        }
        return found;
    }

    Set<String> numbersFor(String name) {
        return numbersByName.getOrDefault(name, Set.of());
    }

    Set<String> allNumbers() {
        return allNumbers;
    }

    Set<String> cohortNumbers() {
        return cohortNumbers;
    }

    Set<String> knowledgeNumbers() {
        return knowledgeNumbers;
    }

    Set<String> planBudgetNumbers() {
        return planBudgetNumbers;
    }

    boolean isAmbiguous(String name) {
        return identitiesByName.getOrDefault(name, Set.of()).size() > 1;
    }

    List<String> unknownNameCandidates(String cell) {
        List<String> candidates = new ArrayList<>();
        if (unknownNamePatterns.isEmpty()) {
            return candidates;
        }
        String normalizedCell = cell.toLowerCase(Locale.ROOT);
        for (Map.Entry<String, Pattern> shape : unknownNamePatterns.entrySet()) {
            Matcher matcher = shape.getValue().matcher(cell);
            while (matcher.find()) {
                String candidate = matcher.group();
                if (knownNames.contains(candidate.toLowerCase(Locale.ROOT))) {
                    continue;
                }
                String suffixOnwards = normalizedCell.substring(
                        matcher.start() + prefixLengthOf(shape.getKey()));
                if (startsBusinessCompound(suffixOnwards)) {
                    continue;
                }
                if (isPartOfLongerWord(cell, matcher.end())) {
                    continue;
                }
                if (isFollowedByLabelOrQuantity(cell, matcher.end(), candidate)) {
                    continue;
                }
                candidates.add(candidate);
            }
        }
        return candidates;
    }

    static Set<String> numbersIn(String text, Integer analysisPeriodDays) {
        Set<String> numbers = new LinkedHashSet<>();
        String masked = DATE_LITERAL.matcher(text).replaceAll(" ");
        masked = DATE_TIME_SUFFIX.matcher(masked).replaceAll(" ");
        masked = ISO_TIME_TOKEN.matcher(masked).replaceAll(" ");
        masked = CLAUSE_REFERENCE.matcher(masked).replaceAll(" ");
        masked = SHORT_MONTH_DAY.matcher(masked).replaceAll(" ");
        masked = ORDINAL_UNIT.matcher(masked).replaceAll(" ");
        masked = STRUCTURAL_META_COUNT.matcher(masked).replaceAll(" ");
        masked = STRUCTURAL_ROUND.matcher(masked).replaceAll(" ");
        masked = TOP_K_RANK.matcher(masked).replaceAll(" ");
        masked = SUBJECT.matcher(masked).replaceAll(" ");
        masked = CONSECUTIVE_SMALL.matcher(masked).replaceAll(" ");
        masked = STUBBORN_THRESHOLD.matcher(masked).replaceAll(" ");
        masked = maskAnalysisWindows(masked, analysisPeriodDays);
        masked = RANGE_HYPHEN.matcher(masked).replaceAll(" ");
        Matcher matcher = NUMBER.matcher(masked);
        while (matcher.find()) {
            numbers.add(numberKey(matcher.group()));
        }
        return numbers;
    }

    static String numberKey(String token) {
        String value = token == null ? "" : token.trim();
        if (value.endsWith("%")) {
            value = value.substring(0, value.length() - 1);
        }
        if (value.startsWith("+")) {
            value = value.substring(1);
        }
        value = value.replace(",", "");
        try {
            return new BigDecimal(value).stripTrailingZeros().toPlainString();
        } catch (NumberFormatException error) {
            return value.toLowerCase(Locale.ROOT);
        }
    }

    static String stripMarkdownStructure(String line) {
        String stripped = line.replaceFirst("^\\s*#{1,6}\\s*", "")
                .replaceFirst("^\\s*(?:[-*+]|\\d+[.)])\\s+", "")
                .replaceAll("[*_`>]", " ");
        return stripped.replaceFirst("^\\s*(?:[-*+]|\\d+[.)])\\s+", "");
    }

    static boolean isTableSeparator(String line) {
        return line.matches("\\s*\\|?[\\s:|-]+\\|?\\s*") && line.contains("-");
    }

    static boolean[][] structuralTableCellsByLine(String[] stripped, boolean[] skipped) {
        boolean[][] masks = new boolean[stripped.length][];
        boolean[] current = new boolean[0];
        for (int index = 0; index < stripped.length; index++) {
            if (isTableRow(stripped[index])) {
                if (index + 1 < stripped.length && isTableSeparator(stripped[index + 1])) {
                    current = headerStructuralCells(stripped[index]);
                }
                masks[index] = current;
                continue;
            }
            if (!skipped[index]) {
                current = new boolean[0];
            }
            masks[index] = current;
        }
        return masks;
    }

    static String[] paragraphNames(String[] stripped, boolean[] skipped, DeliveryFacts facts) {
        String[] names = new String[stripped.length];
        int start = 0;
        while (start < stripped.length) {
            if (skipped[start]) {
                start++;
                continue;
            }
            int end = start;
            while (end + 1 < stripped.length && !skipped[end + 1]) {
                end++;
            }
            Set<String> paragraphNames = new LinkedHashSet<>();
            for (int index = start; index <= end; index++) {
                paragraphNames.addAll(facts.knownNamesIn(stripped[index]));
            }
            String single = paragraphNames.size() == 1 ? paragraphNames.iterator().next() : null;
            for (int index = start; index <= end; index++) {
                names[index] = single;
            }
            start = end + 1;
        }
        return names;
    }

    private static final String GROUNDED_NAME_FOLLOWERS =
            "和与及的在近已未无有被将把是为等对从向因需应可均也都还仍再先曾正";

    private static final Set<String> GROUNDED_PLACEHOLDER_NAMES = Set.of(
            "张三", "李四", "王五", "赵六", "钱七", "孙八", "周九", "吴十");

    static List<String> unknownNameCandidatesForGrounded(String text, Set<String> knownEntityNames) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        Set<String> normalizedKnown = new LinkedHashSet<>();
        Map<String, Integer> maxSuffixByPrefix = new LinkedHashMap<>();
        maxSuffixByPrefix.put("学员", 2);
        maxSuffixByPrefix.put("教练", 2);
        if (knownEntityNames != null) {
            for (String rawName : knownEntityNames) {
                String norm = normalizeName(rawName);
                if (norm.isEmpty()) {
                    continue;
                }
                normalizedKnown.add(norm);
                int len = suffixLengthOf(rawName.trim());
                if (len > 0) {
                    for (String prefix : NAME_PREFIXES) {
                        if (rawName.trim().startsWith(prefix)) {
                            maxSuffixByPrefix.merge(prefix, Math.max(2, Math.min(len, 4)), Math::max);
                            break;
                        }
                    }
                }
            }
        }
        List<String> unknown = new ArrayList<>();
        String normalizedText = text.toLowerCase(Locale.ROOT);
        for (Map.Entry<String, Integer> entry : maxSuffixByPrefix.entrySet()) {
            String prefix = entry.getKey();
            int maxLen = entry.getValue();
            Pattern pattern = Pattern.compile(Pattern.quote(prefix) + "[\\p{IsHan}]{2," + maxLen + "}");
            Matcher matcher = pattern.matcher(text);
            while (matcher.find()) {
                String candidate = matcher.group();
                String normCandidate = candidate.toLowerCase(Locale.ROOT);
                if (normalizedKnown.contains(normCandidate)
                        || matchesLongerKnownName(normalizedText, matcher.start(), normalizedKnown)) {
                    continue;
                }
                String suffixOnwards = normalizedText.substring(matcher.start() + prefix.length());
                if (startsBusinessCompound(suffixOnwards)) {
                    continue;
                }
                String suffix = candidate.substring(prefix.length());
                if (!GROUNDED_PLACEHOLDER_NAMES.contains(suffix)
                        && isPartOfLongerNonBoundaryWord(text, matcher.end())) {
                    continue;
                }
                if (isFollowedByLabelOrQuantity(text, matcher.end(), candidate)) {
                    continue;
                }
                unknown.add(candidate);
            }
        }
        return unknown;
    }

    private static boolean matchesLongerKnownName(
            String normalizedText, int startIndex, Set<String> normalizedKnown) {
        for (String known : normalizedKnown) {
            if (normalizedText.startsWith(known, startIndex)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isPartOfLongerNonBoundaryWord(String cell, int endIndex) {
        if (cell == null || endIndex <= 0 || endIndex >= cell.length()) {
            return false;
        }
        int codePoint = cell.codePointAt(endIndex);
        if (Character.UnicodeScript.of(codePoint) != Character.UnicodeScript.HAN) {
            return false;
        }
        char ch = (char) codePoint;
        return GROUNDED_NAME_FOLLOWERS.indexOf(ch) < 0;
    }

    static boolean isAscii(String value) {
        return value.codePoints().allMatch(codePoint -> codePoint < 128);
    }

    static String normalizeText(String value) {
        return value == null ? "" : value.toLowerCase(Locale.ROOT).trim();
    }

    static String safeFragment(String cell) {
        if (cell == null || cell.isBlank()) {
            return "";
        }
        String redacted = RoleAgentSensitiveDataPolicy.redactModelText(cell)
                .replaceAll("[\\r\\n\\t\\s]+", " ").trim();
        return redacted.length() > 120 ? redacted.substring(0, 120) : redacted;
    }

    private static boolean[] headerStructuralCells(String headerLine) {
        String[] header = headerLine.split("\\|", -1);
        boolean[] mask = new boolean[header.length];
        for (int cell = 0; cell < header.length; cell++) {
            String name = header[cell].replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
            mask[cell] = name.isEmpty() || STRUCTURAL_HEADERS.contains(name);
        }
        return mask;
    }

    private static boolean isTableRow(String line) {
        return line.stripLeading().startsWith("|");
    }

    private static String maskAnalysisWindows(String text, Integer analysisPeriodDays) {
        if (text == null || text.isEmpty() || analysisPeriodDays == null || analysisPeriodDays < 1) {
            return text;
        }
        String period = String.valueOf(analysisPeriodDays);
        Matcher matcher = ANALYSIS_WINDOW.matcher(text);
        StringBuilder masked = new StringBuilder();
        int copied = 0;
        boolean changed = false;
        while (matcher.find()) {
            if (!period.equals(numberKey(matcher.group(1)))) {
                continue;
            }
            masked.append(text, copied, matcher.start()).append(' ');
            copied = matcher.end();
            changed = true;
        }
        if (!changed) {
            return text;
        }
        return masked.append(text, copied, text.length()).toString();
    }

    private static Map<String, Pattern> unknownNamePatterns(Map<String, Integer> suffixLengths) {
        Map<String, Pattern> patterns = new LinkedHashMap<>();
        for (Map.Entry<String, Integer> shape : suffixLengths.entrySet()) {
            if (shape.getValue() <= 0) {
                continue;
            }
            for (String prefix : NAME_PREFIXES) {
                if (!shape.getKey().startsWith(prefix)) {
                    continue;
                }
                patterns.computeIfAbsent(prefix + ":" + shape.getValue(),
                        key -> Pattern.compile(Pattern.quote(prefix)
                                + "[\\p{IsHan}]{1," + shape.getValue() + "}"));
                break;
            }
        }
        return patterns;
    }

    private static Set<String> normalizeNumberSet(Set<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return Set.of();
        }
        Set<String> normalized = new LinkedHashSet<>();
        for (String token : raw) {
            if (token == null || token.isBlank()) {
                continue;
            }
            String key = numberKey(token);
            if (!key.isEmpty()) {
                normalized.add(key);
            }
        }
        return normalized.isEmpty() ? Set.of() : Set.copyOf(normalized);
    }

    private static Set<String> numbersOf(FactLevelClaimRule.FactRow row) {
        Set<String> numbers = new LinkedHashSet<>();
        for (String number : row.numbers()) {
            numbers.add(numberKey(number));
        }
        return numbers;
    }

    private static int suffixLengthOf(String displayName) {
        if (displayName == null) {
            return 0;
        }
        for (String prefix : NAME_PREFIXES) {
            if (displayName.startsWith(prefix) && displayName.length() > prefix.length()) {
                return displayName.codePointCount(prefix.length(), displayName.length());
            }
        }
        return 0;
    }

    private static String normalizeName(String displayName) {
        return displayName == null ? "" : displayName.toLowerCase(Locale.ROOT).trim();
    }

    private static boolean isPartOfLongerWord(String cell, int endIndex) {
        if (cell == null || endIndex <= 0 || endIndex >= cell.length()) {
            return false;
        }
        int codePoint = cell.codePointAt(endIndex);
        return Character.UnicodeScript.of(codePoint) == Character.UnicodeScript.HAN;
    }

    private static boolean isFollowedByLabelOrQuantity(String cell, int endIndex, String candidate) {
        if (cell == null || endIndex < 0 || endIndex >= cell.length()) {
            return false;
        }
        int first = cell.codePointAt(endIndex);
        if (Character.isDigit(first)) {
            return true;
        }
        char follower = (char) first;
        if (NAME_MEASURE_WORDS.indexOf(follower) >= 0) {
            return true;
        }
        return NAME_LABEL_DELIMITERS.indexOf(follower) >= 0 && isFieldLabel(candidate);
    }

    private static boolean isFieldLabel(String candidate) {
        for (String label : NAME_FIELD_LABELS) {
            if (candidate.endsWith(label)) {
                return true;
            }
        }
        return false;
    }

    private static int prefixLengthOf(String shapeKey) {
        int separator = shapeKey.indexOf(':');
        return separator < 0 ? 0 : shapeKey.substring(0, separator).length();
    }

    private static boolean startsBusinessCompound(String text) {
        for (String compound : NAME_COMPOUND_WORDS) {
            if (compound.codePointCount(0, compound.length()) >= 2 && text.startsWith(compound)) {
                return true;
            }
        }
        return false;
    }
}
