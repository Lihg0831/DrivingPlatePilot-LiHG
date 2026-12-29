package com.jiakao.ydt.security.moderation;

import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.security.audit.AuditLogService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 统一内容安全审核中间件（§5.3 / AC-S1-10）。
 *
 * <ul>
 *   <li>全场景（{@code REVIEW / CHAT_MESSAGE / FEEDBACK}）拦截驾培反欺诈/违规引流词、辱骂涉黄涉暴词与配置扩展词；</li>
 *   <li>公开评价（{@code REVIEW}）额外拦截外露手机号与微信号/QQ 号等私下引流联系方式；IM 与反馈保留正常联系能力。</li>
 * </ul>
 */
@Slf4j
@Service
public class ContentModerationService {

    public static final String DEFAULT_BLOCKED_MSG =
            "内容包含违规或风险词汇（如包过/代考/违规引流等），请修改后重新提交";
    public static final String REVIEW_CONTACT_BLOCKED_MSG =
            "公开评价禁止外露手机号、微信号等联系方式或违规引流，请修改后重新提交";

    private static final List<String> FRAUD_KEYWORDS = List.of(
            "包过费", "包过", "免考包过", "保过费", "花钱买证", "买卖驾照", "买驾照", "卖驾照",
            "代考", "替考", "枪手代考", "内部关系免考", "走内部关系", "内部指标免考",
            "卖答案", "考场答案", "作弊器", "加微信私下转账", "私下转账", "微信私转", "支付宝私转",
            "私下汇款", "先转账后拿证");

    private static final Pattern FRAUD_OBFUSCATED_PATTERN = Pattern.compile(
            "包\\s*过\\s*费|免\\s*考\\s*包\\s*过|花\\s*钱\\s*买\\s*证|买\\s*卖\\s*驾\\s*照|买\\s*驾\\s*照|卖\\s*驾\\s*照"
                    + "|内\\s*部\\s*关\\s*系\\s*免\\s*考|卖\\s*答\\s*案|替\\s*考|代\\s*考"
                    + "|加\\s*(?:微\\s*信|v\\s*信|vx|wx).*?(?:私\\s*下)?\\s*转\\s*账|私\\s*下\\s*转\\s*账",
            Pattern.CASE_INSENSITIVE);

    private static final List<String> ABUSE_AND_ILLEGAL_KEYWORDS = List.of(
            "傻逼", "煞笔", "草泥马", "操你妈", "妈的逼", "去死吧", "滚蛋去死", "垃圾废物",
            "畜生不如", "狗娘养的", "王八蛋", "死全家", "脑残废物",
            "色情视频", "裸聊", "约炮", "招嫖", "赌博网站", "网络赌博", "刷单兼职",
            "高利贷", "贩毒", "冰毒", "制毒", "枪支弹药", "爆炸物制作");

    private static final Pattern REVIEW_PHONE_PATTERN = Pattern.compile(
            "(?<!\\d)1[3-9]\\d(?:[\\s-]?\\d{4}){2}(?!\\d)");

    private static final Pattern REVIEW_SOCIAL_CONTACT_PATTERN = Pattern.compile(
            "(?:加|联系|私聊|咨询|搜)?\\s*(?:微信|微信号|vx|wx|v信|威信|企鹅|qq|扣扣)\\s*[:：号]?\\s*[a-zA-Z0-9_-]{5,20}",
            Pattern.CASE_INSENSITIVE);

    private final boolean enabled;
    private final List<String> extraBlockedWords;
    private final AuditLogService auditLogService;

    @Autowired
    public ContentModerationService(
            @Value("${app.moderation.enabled:true}") boolean enabled,
            @Value("${app.moderation.extra-blocked-words:}") String extraBlockedWordsRaw,
            ObjectProvider<AuditLogService> auditLogServiceProvider) {
        this(enabled, extraBlockedWordsRaw,
                auditLogServiceProvider != null ? auditLogServiceProvider.getIfAvailable() : null);
    }

    public ContentModerationService(boolean enabled, String extraBlockedWordsRaw) {
        this(enabled, extraBlockedWordsRaw, (AuditLogService) null);
    }

    public ContentModerationService(
            boolean enabled,
            String extraBlockedWordsRaw,
            AuditLogService auditLogService) {
        this.enabled = enabled;
        this.extraBlockedWords = parseExtraWords(extraBlockedWordsRaw);
        this.auditLogService = auditLogService;
    }

    public void assertAllowed(ModerationScene scene, String content) {
        ModerationResult result = check(scene, content);
        if (!result.allowed()) {
            ModerationScene effectiveScene = scene == null ? ModerationScene.REVIEW : scene;
            recordBlockedAudit(effectiveScene, result);
            throw new BusinessException(400, result.message());
        }
    }

    public ModerationResult check(ModerationScene scene, String content) {
        if (!enabled || content == null || content.isBlank()) {
            return ModerationResult.pass();
        }
        String text = content.trim();
        String lower = text.toLowerCase(Locale.ROOT);
        String compact = lower.replaceAll("[\\s\\p{Punct}，。！？、：；“”‘’（）【】《》·—…]+", "");

        // 1. Fraud / driving-school solicitation (all scenes)
        for (String kw : FRAUD_KEYWORDS) {
            if (lower.contains(kw) || compact.contains(kw)) {
                return ModerationResult.block("FRAUD_SOLICITATION", DEFAULT_BLOCKED_MSG);
            }
        }
        if (FRAUD_OBFUSCATED_PATTERN.matcher(text).find()) {
            return ModerationResult.block("FRAUD_SOLICITATION", DEFAULT_BLOCKED_MSG);
        }

        // 2. Abuse / illegal / NSFW / violence (all scenes)
        for (String kw : ABUSE_AND_ILLEGAL_KEYWORDS) {
            if (lower.contains(kw) || compact.contains(kw)) {
                return ModerationResult.block("ABUSE_OR_ILLEGAL", DEFAULT_BLOCKED_MSG);
            }
        }

        // 3. Configured extra blocked words (all scenes)
        for (String word : extraBlockedWords) {
            if (lower.contains(word) || compact.contains(word)) {
                return ModerationResult.block("CUSTOM_BLOCKED_WORD", DEFAULT_BLOCKED_MSG);
            }
        }

        // 4. Public review contact-leak guard (REVIEW only; IM & feedback allow normal phone sharing)
        if (scene == ModerationScene.REVIEW) {
            if (REVIEW_PHONE_PATTERN.matcher(text).find()
                    || REVIEW_SOCIAL_CONTACT_PATTERN.matcher(text).find()) {
                return ModerationResult.block("REVIEW_CONTACT_SOLICITATION", REVIEW_CONTACT_BLOCKED_MSG);
            }
        }

        return ModerationResult.pass();
    }

    private void recordBlockedAudit(ModerationScene scene, ModerationResult result) {
        if (auditLogService == null) {
            return;
        }
        try {
            auditLogService.recordEvent(
                    "MODERATION",
                    "CONTENT_BLOCKED",
                    scene.name(),
                    null,
                    "拦截违规内容（场景=" + scene.name() + "，分类=" + result.category() + "）",
                    false,
                    result.message());
        } catch (Throwable ex) {
            log.warn("moderation_audit_record_failed scene={} errorType={}", scene, ex.getClass().getSimpleName());
        }
    }

    private static List<String> parseExtraWords(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        String[] parts = raw.split("[,，;；\\r\\n]+");
        List<String> out = new ArrayList<>();
        for (String p : parts) {
            String trimmed = p == null ? "" : p.trim().toLowerCase(Locale.ROOT);
            if (!trimmed.isEmpty()) {
                out.add(trimmed);
            }
        }
        return List.copyOf(out);
    }

    public enum ModerationScene {
        REVIEW,
        CHAT_MESSAGE,
        FEEDBACK
    }

    public record ModerationResult(boolean allowed, String category, String message) {
        public static ModerationResult pass() {
            return new ModerationResult(true, null, null);
        }

        public static ModerationResult block(String category, String message) {
            return new ModerationResult(false, category, message);
        }
    }
}
