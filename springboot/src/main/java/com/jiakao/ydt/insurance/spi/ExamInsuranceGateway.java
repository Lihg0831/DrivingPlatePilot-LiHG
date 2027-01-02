package com.jiakao.ydt.insurance.spi;

import java.time.LocalDateTime;

/**
 * 「不过包赔」考试险外部网关 SPI。
 * <p>默认由 {@link LocalMockInsuranceGateway} 提供零密钥本地安全实现。</p>
 */
public interface ExamInsuranceGateway {

    String providerCode();

    InsuranceQuote quote(InsuranceQuoteRequest req);

    InsurancePolicyIssueResult issuePolicy(InsuranceIssueRequest req);

    InsurancePolicyQueryResult queryPolicy(String policyNo);

    InsuranceClaimSubmitResult submitClaim(InsuranceClaimGatewayRequest req);

    record InsuranceQuoteRequest(
            String subject,
            Long studentId,
            Integer premiumCents,
            Integer coverageCents) {
    }

    record InsuranceQuote(
            String providerCode,
            String subject,
            int premiumCents,
            int coverageCents,
            int validDays,
            int waitingDays,
            String termsSummary) {
    }

    record InsuranceIssueRequest(
            Long studentId,
            Long studentUserId,
            String subject,
            int premiumCents,
            int coverageCents,
            String idempotencyKey,
            Long orderId,
            Long examRegId) {
    }

    record InsurancePolicyIssueResult(
            boolean success,
            String providerCode,
            String policyNo,
            LocalDateTime issuedAt,
            LocalDateTime expiresAt,
            String errorMessage) {
    }

    record InsurancePolicyQueryResult(
            boolean found,
            String policyNo,
            String status,
            LocalDateTime expiresAt) {
    }

    record InsuranceClaimGatewayRequest(
            String policyNo,
            String claimNo,
            Long failExamRegId,
            int claimCents,
            Long evidenceMediaId) {
    }

    record InsuranceClaimSubmitResult(
            boolean accepted,
            String externalClaimRef,
            String message) {
    }
}
