package com.jiakao.ydt.feedbackai.service;

import com.jiakao.ydt.feedback.dto.FeedbackAiTriageVO;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 按 {@code FeedbackCategoryCatalog} 预定义的有限闭集聚类子归因词表（#9）。
 *
 * <p>规则分诊与 LLM 后置校验均强收敛至该闭集（所有键长度严格 {@code <= 64}），
 * 彻底杜绝自由造词导致的聚类碎裂。</p>
 */
public final class FeedbackClusterCatalog {

    private static final Map<String, List<SubReasonRule>> CATALOG = new LinkedHashMap<>();

    static {
        CATALOG.put("TEACHING_SERVICE", List.of(
                new SubReasonRule("教练态度问题", List.of("态度", "骂", "凶", "脾气", "辱骂", "不耐烦", "吃拿卡要", "索要", "态度差")),
                new SubReasonRule("约车排期困难", List.of("约不上", "排期", "等太久", "练车少", "排不上", "约车难", "长时间")),
                new SubReasonRule("收费退费争议", List.of("退费", "退款", "乱收费", "加价", "隐形收费", "押金", "费用", "收费")),
                new SubReasonRule("教学质量不佳", List.of("教不好", "不教", "敷衍", "水平", "教学", "通过率", "讲解不清")),
                new SubReasonRule("其他", List.of())
        ));
        CATALOG.put("EXAM_BOOKING", List.of(
                new SubReasonRule("约考名额异常", List.of("名额", "约考", "考场名额", "报考失败", "排队", "约不上考")),
                new SubReasonRule("预约冲突失败", List.of("冲突", "无法预约", "预约失败", "重复预约", "时段", "提交不了")),
                new SubReasonRule("考场信息误差", List.of("考场", "地址", "线路", "路线", "导航", "位置", "坐标")),
                new SubReasonRule("签到状态异常", List.of("签到", "打卡", "核销", "状态未更新", "显示未到")),
                new SubReasonRule("其他", List.of())
        ));
        CATALOG.put("QUESTION_AI", List.of(
                new SubReasonRule("题目解析纠错", List.of("解析", "笔误", "错别字", "年份", "新规", "162号令", "解释不清")),
                new SubReasonRule("答案疑似有误", List.of("答案错", "答案有误", "标答", "选错", "判错", "正确答案")),
                new SubReasonRule("AI答疑异常", List.of("AI", "智能体", "答疑", "胡说", "幻觉", "加载失败", "讲题", "简报")),
                new SubReasonRule("题库缺题旧题", List.of("缺题", "旧题", "重复题", "图片打不开", "缺图", "章节错")),
                new SubReasonRule("其他", List.of())
        ));
        CATALOG.put("SCHEDULE_TRAINING", List.of(
                new SubReasonRule("排班同步异常", List.of("排班", "时段", "同步", "显示错误", "约车记录")),
                new SubReasonRule("签到打卡失败", List.of("签到", "打卡", "定位", "签不了", "异常")),
                new SubReasonRule("课时记录偏差", List.of("课时", "学时", "漏记", "少算", "培训记录", "评分")),
                new SubReasonRule("其他", List.of())
        ));
        CATALOG.put("STUDENT_APPEAL", List.of(
                new SubReasonRule("学员爽约缺勤", List.of("爽约", "缺勤", "迟到", "没来", "放鸽子", "失联")),
                new SubReasonRule("教学沟通分歧", List.of("沟通", "分歧", "配合", "争执", "纠纷", "换教练")),
                new SubReasonRule("考试异常报备", List.of("考试", "挂科", "缺考", "作弊", "异常", "报备")),
                new SubReasonRule("其他", List.of())
        ));
        CATALOG.put("ACCOUNT_DATA", List.of(
                new SubReasonRule("登录权限异常", List.of("登录", "密码", "无权限", "403", "401", "过期", "闪退", "踢出")),
                new SubReasonRule("统计数据偏差", List.of("统计", "数据", "报表", "人数不对", "偏差", "不准", "延迟")),
                new SubReasonRule("资料无法更新", List.of("资料", "修改", "头像", "手机号", "保存失败", "绑不上")),
                new SubReasonRule("其他", List.of())
        ));
        CATALOG.put("QUALIFICATION_INFO", List.of(
                new SubReasonRule("资质审核进度", List.of("审核", "审批", "进度", "入驻", "多久通过", "待审")),
                new SubReasonRule("驾校资料变更", List.of("更名", "地址", "许可证", "营业执照", "资料变更", "联系方式")),
                new SubReasonRule("收费价格更新", List.of("价格", "班型", "C1", "C2", "学费", "报价")),
                new SubReasonRule("其他", List.of())
        ));
        CATALOG.put("DATA_APPEAL", List.of(
                new SubReasonRule("恶意差评申诉", List.of("恶意", "差评", "刷差评", "同行", "虚假评价", "删除评价", "申诉")),
                new SubReasonRule("评分统计核查", List.of("评分", "星级", "均分", "口碑", "统计不准", "计算")),
                new SubReasonRule("榜单数据疑问", List.of("榜单", "排名", "曝光", "推荐", "通过率")),
                new SubReasonRule("其他", List.of())
        ));
        CATALOG.put("COOPERATION", List.of(
                new SubReasonRule("推广合作咨询", List.of("推广", "广告", "合作", "投放", "活动", "联合")),
                new SubReasonRule("机构入驻对接", List.of("入驻", "对接", "加盟", "分校", "集团", "商务")),
                new SubReasonRule("批量功能定制", List.of("定制", "接口", "批量", "导入", "专属")),
                new SubReasonRule("其他", List.of())
        ));
        CATALOG.put("PRODUCT_SUGGESTION", List.of(
                new SubReasonRule("交互体验优化", List.of("界面", "排版", "样式", "不好找", "体验", "优化", "字体", "操作")),
                new SubReasonRule("新增功能建议", List.of("建议增加", "希望支持", "新增", "能不能加", "功能建议", "导出", "提醒")),
                new SubReasonRule("页面卡顿故障", List.of("卡顿", "慢", "打不开", "白屏", "报错", "bug", "崩溃", "加载")),
                new SubReasonRule("其他", List.of())
        ));
    }

    private FeedbackClusterCatalog() {
    }

    public static List<String> allowedKeysForCategory(String rawCategory) {
        String category = normalizeCategory(rawCategory);
        List<SubReasonRule> rules = CATALOG.get(category);
        if (rules == null || rules.isEmpty()) {
            return List.of(category + ":其他");
        }
        List<String> keys = new ArrayList<>(rules.size());
        for (SubReasonRule rule : rules) {
            keys.add(category + ":" + rule.subReason());
        }
        return List.copyOf(keys);
    }

    public static String matchRuleClusterKey(String rawCategory, String title, String content) {
        String category = normalizeCategory(rawCategory);
        List<SubReasonRule> rules = CATALOG.get(category);
        if (rules == null || rules.isEmpty()) {
            return clampKey(category + ":其他");
        }
        String text = ((title == null ? "" : title) + " " + (content == null ? "" : content))
                .toLowerCase(Locale.ROOT);
        SubReasonRule bestRule = null;
        int bestHits = 0;
        for (SubReasonRule rule : rules) {
            if (rule.keywords().isEmpty()) {
                continue;
            }
            int hits = 0;
            for (String kw : rule.keywords()) {
                if (text.contains(kw.toLowerCase(Locale.ROOT))) {
                    hits++;
                }
            }
            if (hits > bestHits) {
                bestHits = hits;
                bestRule = rule;
            }
        }
        String subReason = bestRule != null ? bestRule.subReason() : "其他";
        return clampKey(category + ":" + subReason);
    }

    /**
     * 将 LLM 输出的候选 clusterKey 严格收敛到对应分类的闭集内。
     */
    public static String normalizeToClosedSet(
            String rawCategory,
            String candidateClusterKey,
            String title,
            String content) {
        String category = normalizeCategory(rawCategory);
        List<String> allowed = allowedKeysForCategory(category);
        if (candidateClusterKey != null && !candidateClusterKey.isBlank()) {
            String trimmed = candidateClusterKey.trim();
            for (String key : allowed) {
                if (key.equalsIgnoreCase(trimmed)) {
                    return key;
                }
            }
            // Allow matching when model returned only the sub-reason suffix (e.g. "约考名额异常")
            String suffix = trimmed.contains(":")
                    ? trimmed.substring(trimmed.indexOf(':') + 1).trim()
                    : trimmed;
            if (!suffix.isEmpty()) {
                for (String key : allowed) {
                    String allowedSuffix = key.substring(key.indexOf(':') + 1);
                    if (allowedSuffix.equals(suffix)) {
                        return key;
                    }
                }
            }
        }
        return matchRuleClusterKey(category, title, content);
    }

    public static String clusterLabel(String clusterKey, String roleCode) {
        return FeedbackAiTriageVO.formatClusterLabel(clusterKey, roleCode);
    }

    private static String normalizeCategory(String rawCategory) {
        if (rawCategory == null || rawCategory.isBlank()) {
            return "PRODUCT_SUGGESTION";
        }
        String norm = rawCategory.trim().toUpperCase(Locale.ROOT);
        return CATALOG.containsKey(norm) ? norm : "PRODUCT_SUGGESTION";
    }

    private static String clampKey(String key) {
        return key.length() <= 64 ? key : key.substring(0, 64);
    }

    private record SubReasonRule(String subReason, List<String> keywords) {
    }
}
