package com.jiakao.ydt.security.auth;

import com.jiakao.ydt.common.ResultCode;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.security.captcha.SvgCaptchaService;
import com.jiakao.ydt.security.state.SecurityStateStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Locale;
import java.util.Objects;

/**
 * 渐进式登录防爆破守卫（§4.2 / Review Focus #3）：
 * - 按 username 连续失败 >= 3 次：强制图形验证码（返回 {@link ResultCode#CAPTCHA_REQUIRED} 4011）；
 * - 严格按 (username, clientIp) 连续失败 >= 5 次：锁定 15 分钟（返回 {@link ResultCode#ACCOUNT_LOCKED} 423），
 *   避免远程跨 IP 恶意 DoS 锁死管理员账号。
 */
@Service
public class LoginProtectionService {

    private static final String USER_FAIL_PREFIX = "sec:login:user:";
    private static final String PAIR_FAIL_PREFIX = "sec:login:pair:";
    private static final String PAIR_LOCK_PREFIX = "sec:login:lock:";

    private final SecurityStateStore stateStore;
    private final SvgCaptchaService captchaService;
    private final boolean enabled;
    private final int captchaFailThreshold;
    private final int lockFailThreshold;
    private final int lockDurationMinutes;

    @Autowired
    public LoginProtectionService(
            SecurityStateStore stateStore,
            SvgCaptchaService captchaService,
            @Value("${app.security.login-protection-enabled:true}") boolean enabled,
            @Value("${app.security.captcha-fail-threshold:3}") int captchaFailThreshold,
            @Value("${app.security.lock-fail-threshold:5}") int lockFailThreshold,
            @Value("${app.security.lock-duration-minutes:15}") int lockDurationMinutes) {
        this.stateStore = Objects.requireNonNull(stateStore, "stateStore");
        this.captchaService = Objects.requireNonNull(captchaService, "captchaService");
        this.enabled = enabled;
        this.captchaFailThreshold = Math.max(1, captchaFailThreshold);
        this.lockFailThreshold = Math.max(this.captchaFailThreshold, lockFailThreshold);
        this.lockDurationMinutes = Math.max(1, lockDurationMinutes);
    }

    public void assertAllowedAndVerifyCaptcha(
            String username, String clientIp, String captchaId, String captchaCode) {
        if (!enabled) {
            return;
        }
        String u = normalizeUsername(username);
        String ip = normalizeIp(clientIp);
        if (stateStore.get(pairLockKey(u, ip)).isPresent()) {
            throw new BusinessException(ResultCode.ACCOUNT_LOCKED.getCode(), lockoutMessage());
        }
        long userFailures = stateStore.getCount(userFailKey(u));
        if (userFailures >= captchaFailThreshold) {
            if (captchaId == null || captchaId.isBlank() || captchaCode == null || captchaCode.isBlank()) {
                throw new BusinessException(ResultCode.CAPTCHA_REQUIRED.getCode(),
                        "连续登录失败次数较多，请输入图形验证码");
            }
            if (!captchaService.verifyAndConsume(captchaId, captchaCode)) {
                throw new BusinessException(ResultCode.CAPTCHA_REQUIRED.getCode(),
                        "图形验证码错误或已过期，请重新输入");
            }
        }
    }

    /**
     * 记录一次密码验证失败；当 (username, clientIp) 达到锁定阈值时置入 15 分钟锁定并返回 true。
     */
    public boolean recordFailure(String username, String clientIp) {
        if (!enabled) {
            return false;
        }
        String u = normalizeUsername(username);
        String ip = normalizeIp(clientIp);
        Duration window = Duration.ofMinutes(lockDurationMinutes);
        stateStore.incrementWithWindow(userFailKey(u), window);
        long pairFailures = stateStore.incrementWithWindow(pairFailKey(u, ip), window);
        if (pairFailures >= lockFailThreshold) {
            stateStore.put(pairLockKey(u, ip), "1", window);
            return true;
        }
        return false;
    }

    public void clearFailures(String username, String clientIp) {
        if (!enabled) {
            return;
        }
        String u = normalizeUsername(username);
        String ip = normalizeIp(clientIp);
        stateStore.delete(userFailKey(u));
        stateStore.delete(pairFailKey(u, ip));
        stateStore.delete(pairLockKey(u, ip));
    }

    public boolean isCaptchaRequired(String username) {
        if (!enabled) {
            return false;
        }
        return stateStore.getCount(userFailKey(normalizeUsername(username))) >= captchaFailThreshold;
    }

    public boolean isLocked(String username, String clientIp) {
        if (!enabled) {
            return false;
        }
        return stateStore.get(pairLockKey(normalizeUsername(username), normalizeIp(clientIp))).isPresent();
    }

    public String lockoutMessage() {
        return "连续登录失败次数过多，当前网络下账号已临时锁定 " + lockDurationMinutes + " 分钟，请稍后再试";
    }

    private static String userFailKey(String normalizedUser) {
        return USER_FAIL_PREFIX + normalizedUser;
    }

    private static String pairFailKey(String normalizedUser, String normalizedIp) {
        return PAIR_FAIL_PREFIX + normalizedUser + ":" + normalizedIp;
    }

    private static String pairLockKey(String normalizedUser, String normalizedIp) {
        return PAIR_LOCK_PREFIX + normalizedUser + ":" + normalizedIp;
    }

    private static String normalizeUsername(String username) {
        if (username == null || username.isBlank()) {
            return "anonymous";
        }
        String cleaned = username.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9._@-]", "_");
        return cleaned.length() <= 64 ? cleaned : cleaned.substring(0, 64);
    }

    private static String normalizeIp(String clientIp) {
        if (clientIp == null || clientIp.isBlank()) {
            return "unknown";
        }
        String cleaned = clientIp.trim().replaceAll("[^A-Za-z0-9:._-]", "_");
        return cleaned.length() <= 64 ? cleaned : cleaned.substring(0, 64);
    }
}
