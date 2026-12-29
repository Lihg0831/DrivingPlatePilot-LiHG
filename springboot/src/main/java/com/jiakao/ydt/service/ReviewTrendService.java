package com.jiakao.ydt.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.jiakao.ydt.dto.AiReviewTrendVO;
import com.jiakao.ydt.entity.BizReview;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.BizReviewMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Read-only time-series and star-distribution aggregator over {@code biz_review}.
 * Enforces strict school-level isolation for {@code SCHOOL} callers and active-school filtering for public queries.
 */
@Service
public class ReviewTrendService {

    private static final DateTimeFormatter MM_DD = DateTimeFormatter.ofPattern("MM-dd");
    private static final DateTimeFormatter YYYY_MM = DateTimeFormatter.ofPattern("yyyy-MM");

    private final BizReviewMapper reviewMapper;
    private final SysSchoolMapper schoolMapper;
    private final SysCoachMapper coachMapper;
    private final SysUserMapper userMapper;

    public ReviewTrendService(
            BizReviewMapper reviewMapper,
            SysSchoolMapper schoolMapper,
            SysCoachMapper coachMapper,
            SysUserMapper userMapper) {
        this.reviewMapper = Objects.requireNonNull(reviewMapper, "reviewMapper");
        this.schoolMapper = schoolMapper;
        this.coachMapper = coachMapper;
        this.userMapper = userMapper;
    }

    /**
     * Builds the workspace dashboard review trend. Defaults to 90 days; if 90 days has no reviews
     * while historical reviews exist within 365 days, automatically widens to 365 days with explicit title.
     */
    public AiReviewTrendVO buildDashboardTrend(Long forcedSchoolId, LocalDateTime now) {
        LocalDateTime effectiveNow = now == null ? LocalDateTime.now() : now;
        String scopeLabel = forcedSchoolId == null ? "全平台学员评价" : "本校学员评价";
        AiReviewTrendVO trend90 = buildScopedTrend(forcedSchoolId, scopeLabel, "", 90, effectiveNow);
        if (trend90.totalReviews() > 0) {
            return trend90;
        }
        AiReviewTrendVO trend365 = buildScopedTrend(forcedSchoolId, scopeLabel, "", 365, effectiveNow);
        return trend365.totalReviews() > 0 ? trend365 : trend90;
    }

    /**
     * Builds a public review trend filtered by optional school/coach name keywords across active schools.
     */
    public AiReviewTrendVO buildPublicTrend(
            String schoolKeyword,
            String coachKeyword,
            Integer requestedDays,
            LocalDateTime now) {
        String cleanSchool = safeTrim(schoolKeyword);
        String cleanCoach = safeTrim(coachKeyword);
        String scope = buildPublicScopeLabel(cleanSchool, cleanCoach);
        return aggregate(null, true, scope, cleanSchool, cleanCoach, requestedDays, now);
    }

    /**
     * Builds an authenticated role-scoped review trend ({@code forcedSchoolId != null} for {@code SCHOOL},
     * {@code null} for {@code ADMIN}).
     */
    public AiReviewTrendVO buildScopedTrend(
            Long forcedSchoolId,
            String scopeLabel,
            String coachKeyword,
            Integer requestedDays,
            LocalDateTime now) {
        String resolvedScope = safeTrim(scopeLabel);
        if (resolvedScope.isEmpty()) {
            resolvedScope = forcedSchoolId == null ? "全平台学员评价" : "本校学员评价";
        }
        return aggregate(forcedSchoolId, false, resolvedScope, "", safeTrim(coachKeyword), requestedDays, now);
    }

    private AiReviewTrendVO aggregate(
            Long forcedSchoolId,
            boolean publicActiveOnly,
            String scopeLabel,
            String schoolKeyword,
            String coachKeyword,
            Integer requestedDays,
            LocalDateTime now) {
        int windowDays = clampDays(requestedDays);
        LocalDateTime effectiveNow = now == null ? LocalDateTime.now() : now;
        LocalDate endDate = effectiveNow.toLocalDate();
        LocalDate startDate = endDate.minusDays(windowDays - 1L);
        LocalDateTime startTime = startDate.atStartOfDay();
        LocalDateTime endExclusive = endDate.plusDays(1L).atStartOfDay();

        QueryWrapper<BizReview> query = new QueryWrapper<>();
        if (forcedSchoolId != null) {
            query.eq("school_id", forcedSchoolId);
        }
        query.eq("hidden", 0)
                .ge("create_time", startTime)
                .lt("create_time", endExclusive)
                .orderByAsc("create_time");

        List<BizReview> rawRows = safeList(reviewMapper.selectList(query));
        Map<Long, SysSchool> schoolsById = loadSchools();
        Map<Long, String> coachNamesById = coachKeyword.isEmpty() ? Map.of() : loadCoachNames();

        List<NormalizedReview> matched = new ArrayList<>();
        for (BizReview row : rawRows) {
            if (row == null || row.getCreateTime() == null || Integer.valueOf(1).equals(row.getHidden())) {
                continue;
            }
            if (forcedSchoolId != null && !Objects.equals(forcedSchoolId, row.getSchoolId())) {
                continue;
            }
            LocalDate date = row.getCreateTime().toLocalDate();
            if (date.isBefore(startDate) || date.isAfter(endDate)) {
                continue;
            }
            if (publicActiveOnly && !schoolsById.isEmpty()) {
                SysSchool school = schoolsById.get(row.getSchoolId());
                if (school == null || (school.getStatus() != null && school.getStatus() != 1)) {
                    continue;
                }
            }
            if (!schoolKeyword.isEmpty()) {
                SysSchool school = schoolsById.get(row.getSchoolId());
                boolean nameMatch = school != null
                        && (containsIgnoreCase(school.getName(), schoolKeyword)
                        || containsIgnoreCase(school.getShortName(), schoolKeyword));
                if (!nameMatch) {
                    continue;
                }
            }
            if (!coachKeyword.isEmpty()) {
                String coachName = coachNamesById.getOrDefault(row.getCoachId(), "");
                if (!containsIgnoreCase(coachName, coachKeyword)) {
                    continue;
                }
            }
            NormalizedReview normalized = normalizeStars(date, row.getSchoolStars(), row.getCoachStars());
            if (normalized != null) {
                matched.add(normalized);
            }
        }

        String title = "近 " + windowDays + " 天学员评价趋势";
        List<DateBucket> buckets = buildDateBuckets(startDate, endDate, windowDays);
        List<AiReviewTrendVO.TrendPoint> points = new ArrayList<>(buckets.size());
        for (DateBucket bucket : buckets) {
            long count = 0L;
            long sumSchool = 0L;
            long sumCoach = 0L;
            long positive = 0L;
            for (NormalizedReview item : matched) {
                if (!item.date().isBefore(bucket.start()) && !item.date().isAfter(bucket.end())) {
                    count++;
                    sumSchool += item.schoolStars();
                    sumCoach += item.coachStars();
                    if (item.isPositive()) {
                        positive++;
                    }
                }
            }
            if (count == 0L) {
                points.add(new AiReviewTrendVO.TrendPoint(bucket.label(), 0L, 0.0, 0.0, 0.0));
            } else {
                points.add(new AiReviewTrendVO.TrendPoint(
                        bucket.label(),
                        count,
                        round2((double) sumSchool / count),
                        round2((double) sumCoach / count),
                        round2((positive * 100.0) / count)));
            }
        }

        long total = matched.size();
        if (total == 0L) {
            return new AiReviewTrendVO(
                    AiReviewTrendVO.TYPE_REVIEW_TREND,
                    title,
                    scopeLabel,
                    windowDays,
                    0L,
                    0.0,
                    0.0,
                    0.0,
                    0L,
                    AiReviewTrendVO.defaultEmptyStars(),
                    points);
        }

        long totalSchoolStars = 0L;
        long totalCoachStars = 0L;
        long positiveCount = 0L;
        long lowStarCount = 0L;
        long[] starCounts = new long[6];

        for (NormalizedReview item : matched) {
            totalSchoolStars += item.schoolStars();
            totalCoachStars += item.coachStars();
            if (item.isPositive()) {
                positiveCount++;
            }
            if (item.isLowStar()) {
                lowStarCount++;
            }
            int overallStar = clampStar((int) Math.round((item.schoolStars() + item.coachStars()) / 2.0));
            starCounts[overallStar]++;
        }

        List<AiReviewTrendVO.StarBucket> distribution = new ArrayList<>(5);
        for (int star = 5; star >= 1; star--) {
            long c = starCounts[star];
            distribution.add(new AiReviewTrendVO.StarBucket(star, c, round2((c * 100.0) / total)));
        }

        return new AiReviewTrendVO(
                AiReviewTrendVO.TYPE_REVIEW_TREND,
                title,
                scopeLabel,
                windowDays,
                total,
                round2((double) totalSchoolStars / total),
                round2((double) totalCoachStars / total),
                round2((positiveCount * 100.0) / total),
                lowStarCount,
                distribution,
                points);
    }

    private Map<Long, SysSchool> loadSchools() {
        if (schoolMapper == null) {
            return Map.of();
        }
        List<SysSchool> schools = safeList(schoolMapper.selectList(new QueryWrapper<>()));
        Map<Long, SysSchool> map = new HashMap<>();
        for (SysSchool s : schools) {
            if (s != null && s.getId() != null) {
                map.put(s.getId(), s);
            }
        }
        return map;
    }

    private Map<Long, String> loadCoachNames() {
        if (coachMapper == null) {
            return Map.of();
        }
        List<SysCoach> coaches = safeList(coachMapper.selectList(new QueryWrapper<>()));
        Set<Long> userIds = new HashSet<>();
        for (SysCoach c : coaches) {
            if (c != null && c.getUserId() != null) {
                userIds.add(c.getUserId());
            }
        }
        Map<Long, String> userNames = new HashMap<>();
        if (userMapper != null && !userIds.isEmpty()) {
            for (SysUser u : safeList(userMapper.selectBatchIds(userIds))) {
                if (u != null && u.getId() != null) {
                    String display = (u.getNickname() != null && !u.getNickname().isBlank())
                            ? u.getNickname().trim()
                            : safeTrim(u.getUsername());
                    userNames.put(u.getId(), display);
                }
            }
        }
        Map<Long, String> byCoachId = new HashMap<>();
        for (SysCoach c : coaches) {
            if (c != null && c.getId() != null) {
                byCoachId.put(c.getId(), userNames.getOrDefault(c.getUserId(), ""));
            }
        }
        return byCoachId;
    }

    private static List<DateBucket> buildDateBuckets(LocalDate startDate, LocalDate endDate, int windowDays) {
        List<DateBucket> buckets = new ArrayList<>();
        if (windowDays <= 14) {
            for (LocalDate d = startDate; !d.isAfter(endDate); d = d.plusDays(1)) {
                buckets.add(new DateBucket(MM_DD.format(d), d, d));
            }
            return buckets;
        }
        if (windowDays <= 120) {
            int targetCount = 6;
            for (int i = 0; i < targetCount; i++) {
                long offsetStart = Math.round((double) i * windowDays / targetCount);
                long offsetEnd = Math.round((double) (i + 1) * windowDays / targetCount) - 1L;
                LocalDate bStart = startDate.plusDays(Math.max(0L, offsetStart));
                LocalDate bEnd = (i == targetCount - 1)
                        ? endDate
                        : startDate.plusDays(Math.max(offsetStart, Math.min(windowDays - 1L, offsetEnd)));
                if (!bStart.isAfter(endDate)) {
                    buckets.add(new DateBucket(MM_DD.format(bEnd), bStart, bEnd));
                }
            }
            return buckets;
        }
        YearMonth startYm = YearMonth.from(startDate);
        YearMonth endYm = YearMonth.from(endDate);
        for (YearMonth ym = startYm; !ym.isAfter(endYm); ym = ym.plusMonths(1)) {
            LocalDate bStart = ym.atDay(1).isBefore(startDate) ? startDate : ym.atDay(1);
            LocalDate bEnd = ym.atEndOfMonth().isAfter(endDate) ? endDate : ym.atEndOfMonth();
            buckets.add(new DateBucket(YYYY_MM.format(ym), bStart, bEnd));
        }
        return buckets;
    }

    private static NormalizedReview normalizeStars(LocalDate date, Integer rawSchool, Integer rawCoach) {
        if (rawSchool == null && rawCoach == null) {
            return null;
        }
        int s = clampStar(rawSchool != null ? rawSchool : rawCoach);
        int c = clampStar(rawCoach != null ? rawCoach : rawSchool);
        return new NormalizedReview(date, s, c);
    }

    private static String buildPublicScopeLabel(String schoolKeyword, String coachKeyword) {
        if (!schoolKeyword.isEmpty() && !coachKeyword.isEmpty()) {
            return schoolKeyword + " · " + coachKeyword;
        }
        if (!schoolKeyword.isEmpty()) {
            return schoolKeyword;
        }
        if (!coachKeyword.isEmpty()) {
            return coachKeyword + "教练";
        }
        return "全平台公开评价";
    }

    private static int clampDays(Integer days) {
        if (days == null) {
            return 90;
        }
        return Math.max(7, Math.min(365, days));
    }

    private static int clampStar(int star) {
        return Math.max(1, Math.min(5, star));
    }

    private static double round2(double value) {
        if (!Double.isFinite(value)) {
            return 0.0;
        }
        return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP).doubleValue();
    }

    private static String safeTrim(String value) {
        return value == null ? "" : value.trim();
    }

    private static boolean containsIgnoreCase(String haystack, String needle) {
        if (haystack == null || needle == null || needle.isEmpty()) {
            return false;
        }
        return haystack.toLowerCase(Locale.ROOT).contains(needle.toLowerCase(Locale.ROOT));
    }

    private static <T> List<T> safeList(List<T> list) {
        return list == null ? List.of() : list;
    }

    private record NormalizedReview(LocalDate date, int schoolStars, int coachStars) {
        boolean isPositive() {
            return schoolStars >= 4 && coachStars >= 4;
        }

        boolean isLowStar() {
            return schoolStars <= 2 || coachStars <= 2;
        }
    }

    private record DateBucket(String label, LocalDate start, LocalDate end) {
    }
}
