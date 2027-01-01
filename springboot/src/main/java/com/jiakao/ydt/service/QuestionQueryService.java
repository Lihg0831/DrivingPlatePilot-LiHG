package com.jiakao.ydt.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.RedisCacheConfig;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.mapper.BizQuestionMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class QuestionQueryService {

    public static final Set<String> SUPPORTED_LICENSE_TYPES = Set.of("C1", "C2", "A", "B", "D", "E", "F");
    public static final String TOPIC_TRAFFIC_SIGN = "TRAFFIC_SIGN";
    public static final String TOPIC_POLICE_GESTURE = "POLICE_GESTURE";

    private final BizQuestionMapper questionMapper;

    @Cacheable(cacheNames = RedisCacheConfig.QUESTIONS_SUBJECT_ALL, key = "#subject")
    public List<BizQuestion> listBySubject(Integer subject) {
        return questionMapper.selectList(new LambdaQueryWrapper<BizQuestion>()
                .eq(BizQuestion::getSubject, subject)
                .orderByAsc(BizQuestion::getId));
    }

    @Cacheable(cacheNames = RedisCacheConfig.QUESTIONS_BY_IDS, key = "T(com.jiakao.ydt.service.QuestionQueryService).idsKey(#ids)")
    public Map<Long, BizQuestion> mapByIds(Collection<Long> ids) {
        List<Long> normalized = normalizeIds(ids);
        if (normalized.isEmpty()) {
            return Map.of();
        }
        return questionMapper.selectList(new LambdaQueryWrapper<BizQuestion>().in(BizQuestion::getId, normalized))
                .stream()
                .collect(Collectors.toMap(BizQuestion::getId, q -> q, (a, b) -> a));
    }

    @Cacheable(cacheNames = RedisCacheConfig.QUESTIONS_CHAPTERS, key = "#subject == null ? 'all' : #subject")
    public List<String> chapters(Integer subject) {
        QueryWrapper<BizQuestion> w = new QueryWrapper<>();
        w.select("distinct chapter").isNotNull("chapter").ne("chapter", "");
        if (subject != null) {
            w.eq("subject", subject);
        }
        List<Object> objs = questionMapper.selectObjs(w);
        return objs.stream()
                .filter(Objects::nonNull)
                .map(Object::toString)
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .distinct()
                .sorted()
                .collect(Collectors.toList());
    }

    public static String idsKey(Collection<Long> ids) {
        return normalizeIds(ids).stream()
                .map(String::valueOf)
                .collect(Collectors.joining(":"));
    }

    /**
     * Redis JSON represents numeric map keys as strings. Keep callers correct
     * whether the question map came directly from MySQL or from that cache.
     */
    public static BizQuestion questionById(Map<?, BizQuestion> questions, Long questionId) {
        if (questions == null || questionId == null) {
            return null;
        }
        BizQuestion direct = questions.get(questionId);
        if (direct != null) {
            return direct;
        }
        String expectedKey = String.valueOf(questionId);
        for (Map.Entry<?, BizQuestion> entry : questions.entrySet()) {
            if (expectedKey.equals(String.valueOf(entry.getKey()))) {
                return entry.getValue();
            }
        }
        return null;
    }

    private static List<Long> normalizeIds(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        return ids.stream()
                .filter(Objects::nonNull)
                .distinct()
                .sorted(Comparator.naturalOrder())
                .collect(Collectors.toList());
    }

    public List<BizQuestion> filterQuestions(
            List<BizQuestion> questions,
            String licenseType,
            String regionCode,
            String specialTopic) {
        return filterInMemory(questions, licenseType, regionCode, specialTopic);
    }

    public static List<BizQuestion> filterInMemory(
            List<BizQuestion> questions,
            String licenseType,
            String regionCode,
            String specialTopic) {
        String normLicense = normalizeLicenseTypeFilter(licenseType);
        String normRegion = normalizeRegionCodeFilter(regionCode);
        String normTopic = normalizeSpecialTopicFilter(specialTopic);
        if (questions == null || questions.isEmpty()) {
            return List.of();
        }
        return questions.stream()
                .filter(Objects::nonNull)
                .filter(q -> matchesLicenseType(q, normLicense))
                .filter(q -> matchesRegionCode(q, normRegion))
                .filter(q -> matchesSpecialTopic(q, normTopic))
                .collect(Collectors.toList());
    }

    public static String normalizeLicenseTypeToken(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String token = raw.trim().toUpperCase(Locale.ROOT);
        if ("A1".equals(token) || "A2".equals(token) || "A3".equals(token)) {
            return "A";
        }
        if ("B1".equals(token) || "B2".equals(token)) {
            return "B";
        }
        if (SUPPORTED_LICENSE_TYPES.contains(token)) {
            return token;
        }
        throw new BusinessException(400, "licenseTypes 包含不支持的准驾车型: " + raw);
    }

    public static String normalizeLicenseTypeFilter(String raw) {
        if (raw == null || raw.isBlank()) {
            return "ALL";
        }
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        if ("ALL".equals(upper)) {
            return "ALL";
        }
        return normalizeLicenseTypeToken(upper);
    }

    public static String normalizeLicenseTypesCsv(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        if (raw.trim().length() > 64) {
            throw new BusinessException(400, "licenseTypes 不能超过64个字符");
        }
        Set<String> tokens = new LinkedHashSet<>();
        for (String part : raw.split("[,，\\s]+")) {
            if (part == null || part.isBlank()) {
                continue;
            }
            tokens.add(normalizeLicenseTypeToken(part));
        }
        if (tokens.isEmpty()) {
            return null;
        }
        String joined = String.join(",", tokens);
        if (joined.length() > 64) {
            throw new BusinessException(400, "licenseTypes 不能超过64个字符");
        }
        return joined;
    }

    public static String normalizeRegionCodeFilter(String raw) {
        if (raw == null || raw.isBlank()) {
            return "ALL";
        }
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        if (upper.length() > 32) {
            throw new BusinessException(400, "regionCode 不能超过32个字符");
        }
        if (!upper.matches("[A-Z0-9_-]{1,32}")) {
            throw new BusinessException(400, "regionCode 格式无效");
        }
        return upper;
    }

    public static String normalizeRegionCodeValue(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        if (upper.length() > 32) {
            throw new BusinessException(400, "regionCode 不能超过32个字符");
        }
        if (!upper.matches("[A-Z0-9_-]{1,32}")) {
            throw new BusinessException(400, "regionCode 格式无效");
        }
        return "ALL".equals(upper) ? null : upper;
    }

    public static String normalizeSpecialTopicFilter(String raw) {
        if (raw == null || raw.isBlank()) {
            return "ALL";
        }
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        if (upper.length() > 32) {
            throw new BusinessException(400, "specialTopic 不能超过32个字符");
        }
        if ("ALL".equals(upper) || TOPIC_TRAFFIC_SIGN.equals(upper) || TOPIC_POLICE_GESTURE.equals(upper)) {
            return upper;
        }
        throw new BusinessException(400, "不支持的专项类型: " + raw);
    }

    public static String normalizeSpecialTopicValue(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        if (upper.length() > 32) {
            throw new BusinessException(400, "specialTopic 不能超过32个字符");
        }
        if ("ALL".equals(upper)) {
            return null;
        }
        if (TOPIC_TRAFFIC_SIGN.equals(upper) || TOPIC_POLICE_GESTURE.equals(upper)) {
            return upper;
        }
        throw new BusinessException(400, "specialTopic 仅支持 TRAFFIC_SIGN 或 POLICE_GESTURE");
    }

    public static Set<String> parseLicenseTokenSet(String licenseTypesCsv) {
        if (licenseTypesCsv == null || licenseTypesCsv.isBlank()) {
            return Set.of("C1", "C2");
        }
        Set<String> tokens = new LinkedHashSet<>();
        for (String part : licenseTypesCsv.split("[,，\\s]+")) {
            if (part == null || part.isBlank()) {
                continue;
            }
            String token = part.trim().toUpperCase(Locale.ROOT);
            if ("A1".equals(token) || "A2".equals(token) || "A3".equals(token)) {
                tokens.add("A");
            } else if ("B1".equals(token) || "B2".equals(token)) {
                tokens.add("B");
            } else if (SUPPORTED_LICENSE_TYPES.contains(token)) {
                tokens.add(token);
            }
        }
        return tokens;
    }

    public static boolean matchesLicenseType(BizQuestion question, String normalizedLicenseType) {
        if (question == null) {
            return false;
        }
        if (normalizedLicenseType == null || normalizedLicenseType.isBlank() || "ALL".equalsIgnoreCase(normalizedLicenseType)) {
            return true;
        }
        String target = normalizeLicenseTypeToken(normalizedLicenseType);
        Set<String> tokens = parseLicenseTokenSet(question.getLicenseTypes());
        return tokens.contains(target);
    }

    public static boolean isGenericC1C2(BizQuestion question) {
        if (question == null) {
            return false;
        }
        if (question.getLicenseTypes() == null || question.getLicenseTypes().isBlank()) {
            return true;
        }
        Set<String> tokens = parseLicenseTokenSet(question.getLicenseTypes());
        return tokens.contains("C1") || tokens.contains("C2");
    }

    public static boolean matchesRegionCode(BizQuestion question, String normalizedRegionCode) {
        if (question == null) {
            return false;
        }
        if (normalizedRegionCode == null || normalizedRegionCode.isBlank() || "ALL".equalsIgnoreCase(normalizedRegionCode)) {
            return true;
        }
        String qRegion = question.getRegionCode() == null ? "" : question.getRegionCode().trim().toUpperCase(Locale.ROOT);
        return qRegion.isEmpty() || "ALL".equals(qRegion) || qRegion.equalsIgnoreCase(normalizedRegionCode);
    }

    public static boolean matchesSpecialTopic(BizQuestion question, String normalizedSpecialTopic) {
        if (question == null) {
            return false;
        }
        if (normalizedSpecialTopic == null || normalizedSpecialTopic.isBlank() || "ALL".equalsIgnoreCase(normalizedSpecialTopic)) {
            return true;
        }
        String qTopic = question.getSpecialTopic() == null ? "" : question.getSpecialTopic().trim().toUpperCase(Locale.ROOT);
        if (normalizedSpecialTopic.equalsIgnoreCase(qTopic)) {
            return true;
        }
        String chapter = question.getChapter() == null ? "" : question.getChapter();
        String title = question.getTitle() == null ? "" : question.getTitle();
        if (TOPIC_TRAFFIC_SIGN.equalsIgnoreCase(normalizedSpecialTopic)) {
            return chapter.contains("标志") || chapter.contains("标线")
                    || title.contains("标志") || title.contains("标线");
        }
        if (TOPIC_POLICE_GESTURE.equalsIgnoreCase(normalizedSpecialTopic)) {
            return chapter.contains("手势") || title.contains("手势");
        }
        return false;
    }
}
