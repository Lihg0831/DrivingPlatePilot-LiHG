package com.jiakao.ydt.observability;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.alert.service.AlertNotificationService;
import com.jiakao.ydt.billing.entity.BizPaymentTransaction;
import com.jiakao.ydt.billing.gateway.PaymentGateway;
import com.jiakao.ydt.billing.gateway.PaymentGatewayRouter;
import com.jiakao.ydt.billing.gateway.TradeQueryResult;
import com.jiakao.ydt.billing.mapper.BizPaymentTransactionMapper;
import com.jiakao.ydt.billing.mapper.BizTuitionOrderMapper;
import com.jiakao.ydt.billing.service.PaymentReconcileService;
import com.jiakao.ydt.billing.service.PaymentSettlementService;
import com.jiakao.ydt.finops.config.FinopsProperties;
import com.jiakao.ydt.finops.entity.SysAiFinopsConfig;
import com.jiakao.ydt.finops.service.FinopsBudgetGuard;
import com.jiakao.ydt.finops.service.FinopsUsageService;
import com.jiakao.ydt.mapper.SysUserMapper;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.prometheusmetrics.PrometheusConfig;
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * OPT-05 可观测性指标与 Prometheus 告警规则契约测试。
 */
class ObservabilityMetricsAndAlertsContractTest {

    @Test
    void paymentReconcileServiceRecordsFailuresCounterOnMismatchAndGatewayError() {
        PrometheusMeterRegistry registry = new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);
        BizPaymentTransactionMapper txMapper = mock(BizPaymentTransactionMapper.class);
        BizTuitionOrderMapper orderMapper = mock(BizTuitionOrderMapper.class);
        PaymentGatewayRouter router = mock(PaymentGatewayRouter.class);
        PaymentSettlementService settlementService = mock(PaymentSettlementService.class);
        Clock clock = Clock.fixed(Instant.parse("2027-01-02T04:00:00Z"), ZoneId.of("Asia/Shanghai"));

        BizPaymentTransaction mismatchTx = new BizPaymentTransaction();
        mismatchTx.setId(1L);
        mismatchTx.setOutTradeNo("OUT_MISMATCH_1");
        mismatchTx.setProvider("ALIPAY_SANDBOX");
        mismatchTx.setAmount(new BigDecimal("100.00"));

        BizPaymentTransaction errTx = new BizPaymentTransaction();
        errTx.setId(2L);
        errTx.setOutTradeNo("OUT_ERR_2");
        errTx.setProvider("ALIPAY_SANDBOX");
        errTx.setAmount(new BigDecimal("100.00"));

        when(txMapper.selectPendingReconcile(any(), any(), anyInt())).thenReturn(List.of(mismatchTx, errTx));
        when(orderMapper.selectExpiredUnpaidOrders(any(), anyInt())).thenReturn(List.of());

        PaymentGateway gw = mock(PaymentGateway.class);
        when(router.resolveForExistingProvider("ALIPAY_SANDBOX")).thenReturn(gw);
        when(gw.queryTrade("OUT_MISMATCH_1")).thenReturn(new TradeQueryResult(
                true, "PAID", "OUT_MISMATCH_1", "ALI_1", new BigDecimal("99.00"), null, "TRADE_SUCCESS"));
        when(gw.queryTrade("OUT_ERR_2")).thenThrow(new RuntimeException("gateway timeout"));

        BizPaymentTransaction settled = new BizPaymentTransaction();
        settled.setReconcileStatus("MISMATCH");
        when(settlementService.confirmPaymentSucceeded(
                eq("OUT_MISMATCH_1"), any(), any(), any(), anyBoolean(), any(), any()))
                .thenReturn(settled);

        PaymentReconcileService service = new PaymentReconcileService(
                txMapper, orderMapper, router, settlementService, clock, registry);
        service.runReconcile();

        Counter mismatchCounter = registry.find(PaymentReconcileService.METRIC_RECONCILE_FAILURES)
                .tag("reason", "MISMATCH").counter();
        Counter txErrCounter = registry.find(PaymentReconcileService.METRIC_RECONCILE_FAILURES)
                .tag("reason", "TX_ERROR").counter();
        assertThat(mismatchCounter).isNotNull();
        assertThat(mismatchCounter.count()).isEqualTo(1.0d);
        assertThat(txErrCounter).isNotNull();
        assertThat(txErrCounter.count()).isEqualTo(1.0d);

        assertThat(registry.scrape()).contains("ydt_payment_reconcile_failures_total");
    }

    @Test
    void finopsBudgetGuardExposesDailyBudgetRatioGaugeAndHandlesZeroLimit() {
        PrometheusMeterRegistry registry = new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);
        FinopsProperties props = new FinopsProperties();
        FinopsUsageService usageService = mock(FinopsUsageService.class);
        SysAiFinopsConfig cfg = new SysAiFinopsConfig();
        cfg.setDailyBudgetYuan(new BigDecimal("10.0000"));
        when(usageService.getActiveConfigEntity()).thenReturn(cfg);
        when(usageService.currentSpentSnapshot()).thenReturn(new FinopsUsageService.SpentSnapshot(
                LocalDate.of(2027, 1, 2),
                new BigDecimal("8.500000"),
                new BigDecimal("20.000000")));

        FinopsBudgetGuard guard = new FinopsBudgetGuard(
                props, usageService, mock(AlertNotificationService.class), mock(SysUserMapper.class), registry);

        Gauge gauge = registry.find(FinopsBudgetGuard.METRIC_DAILY_BUDGET_RATIO).gauge();
        assertThat(gauge).isNotNull();
        assertThat(gauge.value()).isEqualTo(0.85d);
        assertThat(registry.scrape()).contains("ydt_finops_daily_budget_ratio");

        cfg.setDailyBudgetYuan(BigDecimal.ZERO);
        assertThat(guard.dailyBudgetRatio()).isEqualTo(0.0d);
    }

    @Test
    @SuppressWarnings("unchecked")
    void prometheusAlertsAndGrafanaDashboardAlignWithExportedMicrometerMetrics() throws Exception {
        Path obsDir = Path.of("..", "deploy", "observability");
        Yaml yaml = new Yaml();

        Map<String, Object> prom = yaml.load(Files.readString(obsDir.resolve("prometheus.yml")));
        assertThat(prom).containsKeys("global", "rule_files", "scrape_configs");
        List<Map<String, Object>> scrapes = (List<Map<String, Object>>) prom.get("scrape_configs");
        assertThat(scrapes).hasSize(1);
        assertThat(scrapes.get(0).get("metrics_path")).isEqualTo("/api/actuator/prometheus");

        Map<String, Object> alerts = yaml.load(Files.readString(obsDir.resolve("alerts.yml")));
        List<Map<String, Object>> groups = (List<Map<String, Object>>) alerts.get("groups");
        assertThat(groups).isNotEmpty();
        List<Map<String, Object>> rules = (List<Map<String, Object>>) groups.get(0).get("rules");
        List<String> alertNames = rules.stream().map(r -> String.valueOf(r.get("alert"))).toList();
        assertThat(alertNames).containsExactlyInAnyOrder(
                "YdtApiHigh5xxRate",
                "YdtAiHighDegradedRatio",
                "YdtPaymentReconcileFailure",
                "YdtMysqlPoolSaturation",
                "YdtAiDailyBudgetWarning",
                "YdtAiDailyBudgetExhausted");

        String rawAlerts = Files.readString(obsDir.resolve("alerts.yml"));
        assertThat(rawAlerts)
                .contains("ydt_api_responses_total")
                .contains("ydt_agent_degraded_ratio")
                .contains("ydt_payment_reconcile_failures_total")
                .contains("hikaricp_connections_active")
                .contains("ydt_finops_daily_budget_ratio");

        ObjectMapper mapper = new ObjectMapper();
        JsonNode dashboard = mapper.readTree(Files.readString(obsDir.resolve("grafana-dashboard-ydt.json")));
        assertThat(dashboard.path("panels").size()).isGreaterThanOrEqualTo(6);
    }
}
