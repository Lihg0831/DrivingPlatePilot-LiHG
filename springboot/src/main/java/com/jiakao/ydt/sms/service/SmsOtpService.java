package com.jiakao.ydt.sms.service;

import com.jiakao.ydt.common.ResultCode;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.StateRedisTemplateProvider;
import com.jiakao.ydt.security.auth.RefreshTokenService;
import com.jiakao.ydt.security.captcha.SvgCaptchaService;
import com.jiakao.ydt.security.state.SecurityStateStore;
import com.jiakao.ydt.security.verify.AliyunSmsVerificationChannel;
import com.jiakao.ydt.security.verify.DevLogVerificationChannel;
import com.jiakao.ydt.security.verify.VerificationChannel;
import com.jiakao.ydt.security.verify.VerificationMessage;
import com.jiakao.ydt.security.verify.VerificationSendResult;
import com.jiakao.ydt.sms.channel.TencentSmsVerificationChannel;
import com.jiakao.ydt.sms.config.SmsProperties;
import com.jiakao.ydt.sms.dto.SmsSendVO;
import com.jiakao.ydt.sms.entity.SysSmsSendLog;
import com.jiakao.ydt.sms.mapper.SysSmsSendLogMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 短信 OTP 生命周期与多维频控核心服务（FEAT-01）：
 * <ul>
 *   <li>发送前强制校验纯 SVG 图形验证码（通过后才消耗短信配额）；</li>
 *   <li>4 维频控（单号 60s 冷却、每小时 <= 5、每日 <= 10、单 IP 每小时 <= 20），越限返回 429；</li>
 *   <li>6 位数字 OTP 以 SHA-256 哈希存于 {@code StateRedisTemplateProvider}（noeviction）或自动内存降级；</li>
 *   <li>5 分钟有效、单次使用立即销毁、连续错 >= 5 次立即作废；</li>
 *   <li>全链路与 {@code sys_sms_send_log} 严禁出现明文手机号或明文 OTP。</li>
 * </ul>
 */
@Slf4j
@Service
public class SmsOtpService {

    public static final ZoneId SHANGHAI_ZONE = ZoneId.of("Asia/Shanghai");
    private static final Pattern CN_MOBILE = Pattern.compile("^1[3-9]\\d{9}$");
    private static final Set<String> OTP_BIZ_TYPES = Set.of(
            "LOGIN", "BIND_PHONE", "PASSWORD_RESET", "ACCOUNT_DELETE");
    private static final Set<String> ALL_BIZ_TYPES = Set.of(
            "LOGIN", "BIND_PHONE", "PASSWORD_RESET", "ACCOUNT_DELETE",
            "NOTIFY_BOOKING", "NOTIFY_ENROLLMENT", "NOTIFY_EXAM_24H", "NOTIFY_APPT_2H", "TEST");

    public static final DefaultRedisScript<Long> COMPARE_AND_CONSUME_OTP_SCRIPT = buildCompareAndConsumeScript();

    private final SmsProperties smsProperties;
    private final SecurityStateStore stateStore;
    @Nullable
    private final SvgCaptchaService captchaService;
    @Nullable
    private final AliyunSmsVerificationChannel aliyunChannel;
    @Nullable
    private final TencentSmsVerificationChannel tencentChannel;
    private final DevLogVerificationChannel devLogChannel;
    @Nullable
    private final SysSmsSendLogMapper smsSendLogMapper;
    private final Clock clock;
    private final SecureRandom secureRandom = new SecureRandom();

    @Autowired
    public SmsOtpService(
            SmsProperties smsProperties,
            ObjectProvider<StateRedisTemplateProvider> stateRedisProvider,
            ObjectProvider<StringRedisTemplate> redisTemplateProvider,
            ObjectProvider<SecurityStateStore> stateStoreProvider,
            ObjectProvider<SvgCaptchaService> captchaServiceProvider,
            ObjectProvider<AliyunSmsVerificationChannel> aliyunChannelProvider,
            ObjectProvider<TencentSmsVerificationChannel> tencentChannelProvider,
            ObjectProvider<DevLogVerificationChannel> devLogChannelProvider,
            ObjectProvider<SysSmsSendLogMapper> smsSendLogMapperProvider) {
        this(
                smsProperties,
                resolveStateStore(stateStoreProvider, stateRedisProvider, redisTemplateProvider),
                captchaServiceProvider == null ? null : captchaServiceProvider.getIfAvailable(),
                aliyunChannelProvider == null ? null : aliyunChannelProvider.getIfAvailable(),
                tencentChannelProvider == null ? null : tencentChannelProvider.getIfAvailable(),
                devLogChannelProvider != null && devLogChannelProvider.getIfAvailable() != null
                        ? devLogChannelProvider.getIfAvailable()
                        : new DevLogVerificationChannel(),
                smsSendLogMapperProvider == null ? null : smsSendLogMapperProvider.getIfAvailable(),
                Clock.system(SHANGHAI_ZONE));
    }

    /** No-arg constructor for lightweight unit tests (uses in-memory fallback state store & DevLog). */
    public SmsOtpService() {
        this(new SmsProperties(), new SecurityStateStore(), null, null, null,
                new DevLogVerificationChannel(), null, Clock.system(SHANGHAI_ZONE));
    }

    public SmsOtpService(
            SmsProperties smsProperties,
            SecurityStateStore stateStore,
            @Nullable SvgCaptchaService captchaService,
            @Nullable AliyunSmsVerificationChannel aliyunChannel,
            @Nullable TencentSmsVerificationChannel tencentChannel,
            @Nullable DevLogVerificationChannel devLogChannel,
            @Nullable SysSmsSendLogMapper smsSendLogMapper,
            @Nullable Clock clock) {
        this.smsProperties = smsProperties == null ? new SmsProperties() : smsProperties;
        this.stateStore = Objects.requireNonNull(stateStore, "stateStore");
        this.captchaService = captchaService;
        this.aliyunChannel = aliyunChannel;
        this.tencentChannel = tencentChannel;
        this.devLogChannel = devLogChannel == null ? new DevLogVerificationChannel() : devLogChannel;
        this.smsSendLogMapper = smsSendLogMapper;
        this.clock = clock == null ? Clock.system(SHANGHAI_ZONE) : clock;
    }

    private static SecurityStateStore resolveStateStore(
            ObjectProvider<StateRedisTemplateProvider> stateRedisProvider,
            ObjectProvider<StringRedisTemplate> redisTemplateProvider) {
        return new SecurityStateStore(stateRedisProvider, redisTemplateProvider);
    }

    private static SecurityStateStore resolveStateStore(
            ObjectProvider<SecurityStateStore> stateStoreProvider,
            ObjectProvider<StateRedisTemplateProvider> stateRedisProvider,
            ObjectProvider<StringRedisTemplate> redisTemplateProvider) {
        SecurityStateStore existing = stateStoreProvider == null ? null : stateStoreProvider.getIfAvailable();
        if (existing != null) {
            return existing;
        }
        return resolveStateStore(stateRedisProvider, redisTemplateProvider);
    }

    public SmsSendVO sendOtp(
            String bizType,
            String rawPhone,
            String clientIp,
            String captchaId,
            String captchaCode) {
        String normalizedBizType = normalizeOtpBizType(bizType);
        String phone = normalizePhone(rawPhone);
        if (captchaService == null || !captchaService.verifyAndConsume(captchaId, captchaCode)) {
            throw new BusinessException(ResultCode.CAPTCHA_REQUIRED.getCode(), "图形验证码错误或已过期，请重新输入");
        }
        return issueAndSendOtpAfterCaptcha(normalizedBizType, phone, clientIp);
    }

    /**
     * 在调用方已完成 SVG 图形验证码与账号归属校验后下发短信 OTP（如 {@code PasswordResetService} 短信通道）。
     */
    public SmsSendVO issueAndSendOtpAfterCaptcha(String bizType, String rawPhone, String clientIp) {
        String normalizedBizType = normalizeOtpBizType(bizType);
        String phone = normalizePhone(rawPhone);
        String phoneHash = phoneHash(phone);
        String phoneMasked = DevLogVerificationChannel.maskPhone(phone);
        String ipHash = ipHash(clientIp);

        enforceRateLimits(phoneHash, ipHash);

        int cooldownSec = Math.max(1, smsProperties.getPhoneCooldownSeconds());
        stateStore.put(cooldownKey(phoneHash), "1", Duration.ofSeconds(cooldownSec));
        stateStore.incrementWithWindow(phoneHourKey(phoneHash), Duration.ofHours(1));
        stateStore.incrementWithWindow(phoneDayKey(phoneHash), Duration.ofHours(24));
        stateStore.incrementWithWindow(ipHourKey(ipHash), Duration.ofHours(1));

        String otp = String.format("%06d", secureRandom.nextInt(1_000_000));
        String otpHash = RefreshTokenService.sha256Hex(otp);
        int ttlSeconds = Math.max(60, smsProperties.getOtpTtlSeconds());
        String oKey = otpKey(normalizedBizType, phoneHash);
        String aKey = attemptsKey(normalizedBizType, phoneHash);

        stateStore.put(oKey, otpHash, Duration.ofSeconds(ttlSeconds));
        stateStore.delete(aKey);

        int expireMinutes = Math.max(1, (ttlSeconds + 59) / 60);
        VerificationMessage message = VerificationMessage.smsOtp(phone, otp, normalizedBizType, expireMinutes);

        VerificationSendResult sendResult = dispatchSms(message, normalizedBizType, phoneHash, phoneMasked, ipHash);
        if (sendResult.errorCode() != null && !sendResult.degraded()) {
            stateStore.delete(oKey);
            throw new BusinessException(502, sendResult.message());
        }
        return new SmsSendVO(phoneMasked, cooldownSec, sendResult.provider(), sendResult.degraded());
    }

    public void verifyAndConsumeOtp(String bizType, String rawPhone, String submittedCode) {
        String normalizedBizType = normalizeOtpBizType(bizType);
        String phone = normalizePhone(rawPhone);
        if (submittedCode == null || submittedCode.isBlank()) {
            throw new BusinessException(400, "短信验证码不能为空");
        }
        String phoneHash = phoneHash(phone);
        String oKey = otpKey(normalizedBizType, phoneHash);
        String aKey = attemptsKey(normalizedBizType, phoneHash);

        String submittedHash = RefreshTokenService.sha256Hex(submittedCode.trim());
        SecurityStateStore.CompareConsumeResult consumeResult = stateStore.compareAndConsume(
                COMPARE_AND_CONSUME_OTP_SCRIPT, oKey, submittedHash);
        if (consumeResult == SecurityStateStore.CompareConsumeResult.MISSING) {
            throw new BusinessException(400, "短信验证码无效或已过期，请重新获取");
        }
        if (consumeResult == SecurityStateStore.CompareConsumeResult.MISMATCH) {
            int ttlSeconds = Math.max(60, smsProperties.getOtpTtlSeconds());
            int maxAttempts = Math.max(1, smsProperties.getOtpMaxAttempts());
            long attempts = stateStore.incrementWithWindow(aKey, Duration.ofSeconds(ttlSeconds));
            if (attempts >= maxAttempts) {
                stateStore.delete(oKey);
                stateStore.delete(aKey);
                throw new BusinessException(400, "短信验证码错误次数过多，已作废，请重新获取");
            }
            throw new BusinessException(400, "短信验证码错误，请核对后重试");
        }

        // 原子核销成功后清理错误尝试计数
        stateStore.delete(aKey);
    }

    private static DefaultRedisScript<Long> buildCompareAndConsumeScript() {
        DefaultRedisScript<Long> script = new DefaultRedisScript<>();
        script.setScriptText("""
                local current = redis.call('GET', KEYS[1])
                if not current then
                    return -1
                end
                if current == ARGV[1] then
                    redis.call('DEL', KEYS[1])
                    return 1
                end
                return 0
                """);
        script.setResultType(Long.class);
        return script;
    }

    public VerificationSendResult sendNotificationSms(
            String bizType,
            String rawPhone,
            String title,
            String content) {
        String normalizedBizType = normalizeAnyBizType(bizType);
        String phone = normalizePhone(rawPhone);
        String phoneHash = phoneHash(phone);
        String phoneMasked = DevLogVerificationChannel.maskPhone(phone);
        VerificationMessage message = VerificationMessage.smsNotification(phone, normalizedBizType, title, content);
        return dispatchSms(message, normalizedBizType, phoneHash, phoneMasked, null);
    }

    public boolean isRealProviderReady() {
        String configured = normalizeProviderName(smsProperties.getProvider());
        if ("ALIYUN".equals(configured)) {
            return aliyunChannel != null && aliyunChannel.isReady();
        }
        if ("TENCENT".equals(configured)) {
            return tencentChannel != null && tencentChannel.isReady();
        }
        return false;
    }

    public VerificationChannel resolveActiveChannel() {
        String configured = normalizeProviderName(smsProperties.getProvider());
        if ("ALIYUN".equals(configured)) {
            if (aliyunChannel != null && aliyunChannel.isReady()) {
                return aliyunChannel;
            }
            if (smsProperties.isAllowDevFallback()) {
                return devLogChannel;
            }
            throw new BusinessException(500, "阿里云短信通道尚未配置完整密钥");
        }
        if ("TENCENT".equals(configured)) {
            if (tencentChannel != null && tencentChannel.isReady()) {
                return tencentChannel;
            }
            if (smsProperties.isAllowDevFallback()) {
                return devLogChannel;
            }
            throw new BusinessException(500, "腾讯云短信通道尚未配置完整密钥");
        }
        return devLogChannel;
    }

    private VerificationSendResult dispatchSms(
            VerificationMessage message,
            String bizType,
            String phoneHash,
            String phoneMasked,
            @Nullable String ipHash) {
        VerificationChannel channel = resolveActiveChannel();
        VerificationSendResult result;
        try {
            result = channel.sendWithResult(message);
        } catch (RuntimeException ex) {
            log.warn("sms_channel_dispatch_exception provider={} bizType={} phone={} errorType={}",
                    channel.channelType(), bizType, phoneMasked, ex.getClass().getSimpleName());
            result = new VerificationSendResult(
                    channel.channelType(),
                    mapProviderLogName(channel.channelType()),
                    false,
                    null,
                    "CHANNEL_EXCEPTION",
                    "短信发送异常，请稍后重试");
        }

        String sendStatus;
        if (result.degraded() || DevLogVerificationChannel.CHANNEL_TYPE.equals(result.channelType())) {
            sendStatus = "DEGRADED_DEV_LOG";
        } else if (result.errorCode() != null) {
            sendStatus = "FAILED";
        } else {
            sendStatus = "SENT";
        }

        recordSendLog(
                phoneHash,
                phoneMasked,
                bizType,
                mapProviderLogName(result.provider()),
                sendStatus,
                result.vendorMsgId(),
                result.errorCode(),
                ipHash);
        return result;
    }

    private void recordSendLog(
            String phoneHash,
            String phoneMasked,
            String bizType,
            String provider,
            String sendStatus,
            @Nullable String vendorMsgId,
            @Nullable String errorCode,
            @Nullable String ipHash) {
        if (smsSendLogMapper == null) {
            return;
        }
        try {
            SysSmsSendLog row = new SysSmsSendLog();
            row.setPhoneHash(phoneHash);
            row.setPhoneMasked(truncate(phoneMasked, 32));
            row.setBizType(truncate(bizType, 32));
            row.setProvider(truncate(provider, 24));
            row.setSendStatus(truncate(sendStatus, 24));
            row.setVendorMsgId(truncate(vendorMsgId, 128));
            row.setErrorCode(truncate(errorCode, 64));
            row.setIpHash(ipHash);
            row.setCreatedAt(LocalDateTime.now(clock));
            smsSendLogMapper.insert(row);
        } catch (RuntimeException ex) {
            log.warn("sms_send_log_insert_failed bizType={} errorType={}", bizType, ex.getClass().getSimpleName());
        }
    }

    private void enforceRateLimits(String phoneHash, String ipHash) {
        if (stateStore.get(cooldownKey(phoneHash)).isPresent()) {
            int cd = Math.max(1, smsProperties.getPhoneCooldownSeconds());
            throw new BusinessException(429, "短信发送过于频繁，请 " + cd + " 秒后再试");
        }
        int hourLimit = smsProperties.getPhonePerHourLimit();
        if (hourLimit > 0 && stateStore.getCount(phoneHourKey(phoneHash)) >= hourLimit) {
            throw new BusinessException(429, "该手机号每小时最多发送 " + hourLimit + " 条短信，请稍后再试");
        }
        int dayLimit = smsProperties.getPhonePerDayLimit();
        if (dayLimit > 0 && stateStore.getCount(phoneDayKey(phoneHash)) >= dayLimit) {
            throw new BusinessException(429, "该手机号今日短信发送次数已达上限（" + dayLimit + " 条），请明天再试");
        }
        int ipLimit = smsProperties.getIpPerHourLimit();
        if (ipLimit > 0 && stateStore.getCount(ipHourKey(ipHash)) >= ipLimit) {
            throw new BusinessException(429, "当前网络请求短信过于频繁，请 1 小时后再试");
        }
    }

    public static String normalizePhone(String rawPhone) {
        if (rawPhone == null || rawPhone.isBlank()) {
            throw new BusinessException(400, "手机号不能为空");
        }
        String cleaned = rawPhone.trim().replaceAll("[\\s-]+", "");
        if (cleaned.startsWith("+86")) {
            cleaned = cleaned.substring(3);
        } else if (cleaned.startsWith("86") && cleaned.length() == 13) {
            cleaned = cleaned.substring(2);
        }
        if (!CN_MOBILE.matcher(cleaned).matches()) {
            throw new BusinessException(400, "请输入正确的 11 位中国大陆手机号");
        }
        return cleaned;
    }

    public static String normalizeOtpBizType(String rawBizType) {
        String normalized = (rawBizType == null || rawBizType.isBlank())
                ? "LOGIN"
                : rawBizType.trim().toUpperCase(Locale.ROOT);
        if (!OTP_BIZ_TYPES.contains(normalized)) {
            throw new BusinessException(400, "不支持的短信验证码业务类型");
        }
        return normalized;
    }

    public static String normalizeAnyBizType(String rawBizType) {
        String normalized = (rawBizType == null || rawBizType.isBlank())
                ? "TEST"
                : rawBizType.trim().toUpperCase(Locale.ROOT);
        if (!ALL_BIZ_TYPES.contains(normalized)) {
            return "TEST";
        }
        return normalized;
    }

    public static String phoneHash(String normalizedPhone) {
        return RefreshTokenService.sha256Hex("ydt:sms:phone:v1|" + normalizedPhone);
    }

    public static String ipHash(@Nullable String clientIp) {
        String ip = (clientIp == null || clientIp.isBlank()) ? "unknown" : clientIp.trim();
        return RefreshTokenService.sha256Hex("ydt:sms:ip:v1|" + ip);
    }

    public static String otpKey(String bizType, String phoneHash) {
        return "sec:sms:otp:" + bizType + ":" + phoneHash;
    }

    public static String attemptsKey(String bizType, String phoneHash) {
        return "sec:sms:att:" + bizType + ":" + phoneHash;
    }

    public static String cooldownKey(String phoneHash) {
        return "rl:sms:cd:" + phoneHash;
    }

    public static String phoneHourKey(String phoneHash) {
        return "rl:sms:ph:1h:" + phoneHash;
    }

    public static String phoneDayKey(String phoneHash) {
        return "rl:sms:ph:1d:" + phoneHash;
    }

    public static String ipHourKey(String ipHash) {
        return "rl:sms:ip:1h:" + ipHash;
    }

    private static String normalizeProviderName(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return "DEVLOG";
        }
        return raw.trim().toUpperCase(Locale.ROOT);
    }

    private static String mapProviderLogName(@Nullable String provider) {
        if (provider == null || provider.isBlank()) {
            return "DEVLOG";
        }
        String upper = provider.trim().toUpperCase(Locale.ROOT);
        if (upper.contains("ALIYUN")) {
            return "ALIYUN";
        }
        if (upper.contains("TENCENT")) {
            return "TENCENT";
        }
        return "DEVLOG";
    }

    @Nullable
    private static String truncate(@Nullable String raw, int maxLen) {
        if (raw == null) {
            return null;
        }
        String t = raw.trim();
        return t.length() <= maxLen ? t : t.substring(0, maxLen);
    }
}
