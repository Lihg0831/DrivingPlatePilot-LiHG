package com.jiakao.ydt.insurance.spi;

import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.UUID;

/**
 * 零密钥本地「不过包赔」考试险网关实现（用于本地开发、CI 与沙箱闭环）。
 */
@Component
public class LocalMockInsuranceGateway implements ExamInsuranceGateway {

    public static final String PROVIDER_CODE = "LOCAL_MOCK";
    public static final int DEFAULT_PREMIUM_CENTS = 9900;
    public static final int DEFAULT_COVERAGE_CENTS = 50000;
    public static final int DEFAULT_VALID_DAYS = 180;
    public static final int DEFAULT_WAITING_DAYS = 0;

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter NO_TIME_FMT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    private final Clock clock;

    public LocalMockInsuranceGateway() {
        this(Clock.system(SHANGHAI));
    }

    public LocalMockInsuranceGateway(Clock clock) {
        this.clock = clock == null ? Clock.system(SHANGHAI) : clock;
    }

    @Override
    public String providerCode() {
        return PROVIDER_CODE;
    }

    @Override
    public InsuranceQuote quote(InsuranceQuoteRequest req) {
        String subject = (req != null && req.subject() != null && !req.subject().isBlank())
                ? req.subject().trim().toUpperCase(Locale.ROOT)
                : "ALL";
        int premiumCents = (req != null && req.premiumCents() != null && req.premiumCents() >= 0)
                ? req.premiumCents()
                : DEFAULT_PREMIUM_CENTS;
        int coverageCents = (req != null && req.coverageCents() != null && req.coverageCents() > 0)
                ? req.coverageCents()
                : DEFAULT_COVERAGE_CENTS;
        String terms = "保障期内（" + DEFAULT_VALID_DAYS + "天）若对应科目正式考试未通过（FAILED），"
                + "可凭官方成绩单或补考缴费凭证申请补考费赔付（最高 ¥"
                + String.format(Locale.ROOT, "%.2f", coverageCents / 100.0)
                + "）；本保障为自愿加购增值服务，绝不默认勾选。";
        return new InsuranceQuote(
                PROVIDER_CODE,
                subject,
                premiumCents,
                coverageCents,
                DEFAULT_VALID_DAYS,
                DEFAULT_WAITING_DAYS,
                terms);
    }

    @Override
    public InsurancePolicyIssueResult issuePolicy(InsuranceIssueRequest req) {
        LocalDateTime now = LocalDateTime.now(clock);
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase(Locale.ROOT);
        String policyNo = "POL" + NO_TIME_FMT.format(now) + suffix;
        return new InsurancePolicyIssueResult(
                true,
                PROVIDER_CODE,
                policyNo,
                now,
                now.plusDays(DEFAULT_VALID_DAYS),
                null);
    }

    @Override
    public InsurancePolicyQueryResult queryPolicy(String policyNo) {
        return new InsurancePolicyQueryResult(
                policyNo != null && !policyNo.isBlank(),
                policyNo,
                "ACTIVE",
                LocalDateTime.now(clock).plusDays(DEFAULT_VALID_DAYS));
    }

    @Override
    public InsuranceClaimSubmitResult submitClaim(InsuranceClaimGatewayRequest req) {
        String extRef = "MOCK_CLM_" + (req != null && req.claimNo() != null ? req.claimNo() : "0");
        return new InsuranceClaimSubmitResult(true, extRef, "已受理补考赔付凭证，进入平台审核");
    }
}
