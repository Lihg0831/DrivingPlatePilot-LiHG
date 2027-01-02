package com.jiakao.ydt.finops.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.jiakao.ydt.alert.service.AlertNotificationService;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.finops.config.FinopsProperties;
import com.jiakao.ydt.finops.dto.BudgetCheckResult;
import com.jiakao.ydt.finops.entity.SysAiFinopsConfig;
import com.jiakao.ydt.finops.model.FinopsFeatureCode;
import com.jiakao.ydt.mapper.SysUserMapper;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

/**
 * 全平台 AI 预算软预警与硬阈值熔断守卫（SPEC §3.1.4）。
 *
 * <p>核心契约：</p>
 * <ul>
 *   <li>{@link FinopsFeatureCode#EMBEDDING} 仅计量不熔断，绝不阻断 RAG 索引或检索；</li>
 *   <li>达软预警比例时推送去重管理员站内预警，正常放行；</li>
 *   <li>达硬阈值且开启熔断时记录 {@code budget_blocked=1} 行并返回中文降级引导，由调用方平滑返回确定性结果。</li>
 * </ul>
 */
@Slf4j
@Service
public class FinopsBudgetGuard {

    public static final String METRIC_DAILY_BUDGET_RATIO = "ydt.finops.daily.budget.ratio";
    public static final String DEFAULT_BLOCKED_MESSAGE =
            "AI 平台预算已达当日/当月上限，已切换为确定性规则方案";

    private final FinopsProperties finopsProperties;
    private final FinopsUsageService usageService;
    @Nullable
    private final AlertNotificationService alertNotificationService;
    @Nullable
    private final SysUserMapper userMapper;

    @Autowired
    public FinopsBudgetGuard(
            FinopsProperties finopsProperties,
            FinopsUsageService usageService,
            ObjectProvider<AlertNotificationService> alertServiceProvider,
            ObjectProvider<SysUserMapper> userMapperProvider,
            ObjectProvider<MeterRegistry> meterRegistryProvider) {
        this(
                finopsProperties,
                usageService,
                alertServiceProvider == null ? null : alertServiceProvider.getIfAvailable(),
                userMapperProvider == null ? null : userMapperProvider.getIfAvailable(),
                meterRegistryProvider == null ? null : meterRegistryProvider.getIfAvailable());
    }

    public FinopsBudgetGuard(
            FinopsProperties finopsProperties,
            FinopsUsageService usageService,
            @Nullable AlertNotificationService alertNotificationService,
            @Nullable SysUserMapper userMapper) {
        this(finopsProperties, usageService, alertNotificationService, userMapper, null);
    }

    public FinopsBudgetGuard(
            FinopsProperties finopsProperties,
            FinopsUsageService usageService,
            @Nullable AlertNotificationService alertNotificationService,
            @Nullable SysUserMapper userMapper,
            @Nullable MeterRegistry meterRegistry) {
        this.finopsProperties = Objects.requireNonNull(finopsProperties, "finopsProperties");
        this.usageService = Objects.requireNonNull(usageService, "usageService");
        this.alertNotificationService = alertNotificationService;
        this.userMapper = userMapper;
        if (meterRegistry != null) {
            Gauge.builder(METRIC_DAILY_BUDGET_RATIO, this, FinopsBudgetGuard::dailyBudgetRatio)
                    .description("Ratio of daily AI spend to configured daily budget limit")
                    .register(meterRegistry);
        }
    }

    public double dailyBudgetRatio() {
        if (!finopsProperties.isEnabled()) {
            return 0.0d;
        }
        try {
            SysAiFinopsConfig cfg = usageService.getActiveConfigEntity();
            if (cfg == null) {
                return 0.0d;
            }
            BigDecimal dailyLimit = nonNull(cfg.getDailyBudgetYuan());
            if (dailyLimit.compareTo(BigDecimal.ZERO) <= 0) {
                return 0.0d;
            }
            FinopsUsageService.SpentSnapshot spent = usageService.currentSpentSnapshot();
            BigDecimal dailySpent = spent == null ? BigDecimal.ZERO : nonNull(spent.dailySpentYuan());
            return Math.max(0.0d, dailySpent.divide(dailyLimit, 6, RoundingMode.HALF_UP).doubleValue());
        } catch (RuntimeException ex) {
            return 0.0d;
        }
    }

    public BudgetCheckResult checkBudget(
            @Nullable String featureCode,
            @Nullable String roleCode,
            @Nullable Long userId) {
        if (!finopsProperties.isEnabled() || FinopsFeatureCode.EMBEDDING.equalsIgnoreCase(featureCode)) {
            return BudgetCheckResult.normal(
                    BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);
        }

        SysAiFinopsConfig cfg = usageService.getActiveConfigEntity();
        FinopsUsageService.SpentSnapshot spent = usageService.currentSpentSnapshot();

        BigDecimal dailyLimit = nonNull(cfg.getDailyBudgetYuan());
        BigDecimal monthlyLimit = nonNull(cfg.getMonthlyBudgetYuan());
        BigDecimal warnRatio = nonNull(cfg.getSoftWarnRatio());
        BigDecimal dailySpent = nonNull(spent.dailySpentYuan());
        BigDecimal monthlySpent = nonNull(spent.monthlySpentYuan());

        boolean dailyExceeded = dailyLimit.compareTo(BigDecimal.ZERO) > 0
                && dailySpent.compareTo(dailyLimit) >= 0;
        boolean monthlyExceeded = monthlyLimit.compareTo(BigDecimal.ZERO) > 0
                && monthlySpent.compareTo(monthlyLimit) >= 0;

        if ((dailyExceeded || monthlyExceeded) && cfg.isHardCircuitEnabledFlag()) {
            notifyAdminsWarn(spent.date(), dailyExceeded ? "DAILY" : "MONTHLY",
                    dailySpent, dailyLimit, monthlySpent, monthlyLimit, true);
            return BudgetCheckResult.hardBlocked(
                    dailySpent, monthlySpent, dailyLimit, monthlyLimit, DEFAULT_BLOCKED_MESSAGE);
        }

        boolean dailyWarn = dailyLimit.compareTo(BigDecimal.ZERO) > 0
                && dailySpent.compareTo(dailyLimit.multiply(warnRatio)) >= 0;
        boolean monthlyWarn = monthlyLimit.compareTo(BigDecimal.ZERO) > 0
                && monthlySpent.compareTo(monthlyLimit.multiply(warnRatio)) >= 0;

        if (dailyExceeded || monthlyExceeded || dailyWarn || monthlyWarn) {
            String period = (dailyExceeded || dailyWarn) ? "DAILY" : "MONTHLY";
            notifyAdminsWarn(spent.date(), period, dailySpent, dailyLimit, monthlySpent, monthlyLimit, false);
            return BudgetCheckResult.softWarn(dailySpent, monthlySpent, dailyLimit, monthlyLimit);
        }

        return BudgetCheckResult.normal(dailySpent, monthlySpent, dailyLimit, monthlyLimit);
    }

    public BudgetCheckResult checkAndRecordBlocked(
            @Nullable String featureCode,
            @Nullable String roleCode,
            @Nullable Long userId,
            @Nullable Long schoolId,
            @Nullable Long runId,
            @Nullable String providerType,
            @Nullable String modelName,
            @Nullable String tierLevel) {
        BudgetCheckResult result = checkBudget(featureCode, roleCode, userId);
        if (result.blocked()) {
            usageService.recordBlockedCall(
                    roleCode,
                    userId,
                    schoolId,
                    featureCode,
                    runId,
                    providerType,
                    modelName,
                    tierLevel);
        }
        return result;
    }

    private void notifyAdminsWarn(
            LocalDate date,
            String periodType,
            BigDecimal dailySpent,
            BigDecimal dailyLimit,
            BigDecimal monthlySpent,
            BigDecimal monthlyLimit,
            boolean hardBlocked) {
        if (alertNotificationService == null || userMapper == null) {
            return;
        }
        try {
            List<SysUser> admins = userMapper.selectList(
                    new LambdaQueryWrapper<SysUser>()
                            .eq(SysUser::getRoleCode, Roles.ADMIN)
                            .eq(SysUser::getStatus, 1));
            if (admins == null || admins.isEmpty()) {
                return;
            }
            String periodLabel = "DAILY".equals(periodType) ? "今日" : "本月";
            String spentStr = ("DAILY".equals(periodType) ? dailySpent : monthlySpent)
                    .setScale(2, RoundingMode.HALF_UP).toPlainString();
            String limitStr = ("DAILY".equals(periodType) ? dailyLimit : monthlyLimit)
                    .setScale(2, RoundingMode.HALF_UP).toPlainString();
            String title = hardBlocked
                    ? "AI 平台" + periodLabel + "预算已触达硬熔断阈值"
                    : "AI 平台" + periodLabel + "预算已触达软预警线";
            String content = hardBlocked
                    ? periodLabel + " AI 估算消费已达 ¥" + spentStr + "（上限 ¥" + limitStr
                    + "），非向量化智能调用已自动切换为确定性规则降级方案。"
                    : periodLabel + " AI 估算消费已达 ¥" + spentStr + "（预算上限 ¥" + limitStr
                    + "），请关注 FinOps 成本看板或按需调整分级路由与预算额度。";

            for (SysUser admin : admins) {
                if (admin == null || admin.getId() == null) {
                    continue;
                }
                String dedupKey = "FINOPS_BUDGET_" + (hardBlocked ? "BLOCK" : "WARN")
                        + ":" + periodType + ":" + date + ":U" + admin.getId();
                alertNotificationService.emitSystemAlert(new AlertNotificationService.SystemAlertCommand(
                        null,
                        admin.getId(),
                        Roles.ADMIN,
                        hardBlocked ? "FINOPS_HARD_BLOCK" : "FINOPS_SOFT_WARN",
                        hardBlocked ? AlertNotificationService.SEVERITY_HIGH : AlertNotificationService.SEVERITY_MEDIUM,
                        "FINOPS_BUDGET",
                        0L,
                        "全平台 AI FinOps",
                        title,
                        content,
                        "/app/ai-finops",
                        dedupKey,
                        null,
                        null,
                        null,
                        null,
                        null));
            }
        } catch (RuntimeException ex) {
            log.warn("finops_budget_alert_notify_failed errorType={}", ex.getClass().getSimpleName());
        }
    }

    private static BigDecimal nonNull(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }
}
