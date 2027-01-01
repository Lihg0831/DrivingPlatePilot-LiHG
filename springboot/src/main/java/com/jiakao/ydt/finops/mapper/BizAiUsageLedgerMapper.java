package com.jiakao.ydt.finops.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.jiakao.ydt.finops.entity.BizAiUsageLedger;
import lombok.Data;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

@Mapper
public interface BizAiUsageLedgerMapper extends BaseMapper<BizAiUsageLedger> {

    @Select("""
            SELECT COALESCE(SUM(estimated_cost_yuan), 0)
            FROM biz_ai_usage_ledger
            WHERE budget_blocked = 0
              AND ledger_date >= #{startDate}
              AND ledger_date <= #{endDate}
            """)
    BigDecimal sumCostBetween(@Param("startDate") LocalDate startDate, @Param("endDate") LocalDate endDate);

    @Select("""
            SELECT
                COUNT(*) AS totalCalls,
                COALESCE(SUM(CASE WHEN budget_blocked = 0 THEN 1 ELSE 0 END), 0) AS allowedCalls,
                COALESCE(SUM(CASE WHEN budget_blocked = 1 THEN 1 ELSE 0 END), 0) AS blockedCalls,
                COALESCE(SUM(CASE WHEN budget_blocked = 0 AND routed_by_tiering = 1 THEN 1 ELSE 0 END), 0) AS routedCalls,
                COALESCE(SUM(CASE WHEN budget_blocked = 0 AND usage_source = 'PROVIDER' THEN 1 ELSE 0 END), 0) AS providerCalls,
                COALESCE(SUM(CASE WHEN budget_blocked = 0 THEN input_tokens ELSE 0 END), 0) AS inputTokens,
                COALESCE(SUM(CASE WHEN budget_blocked = 0 THEN output_tokens ELSE 0 END), 0) AS outputTokens,
                COALESCE(SUM(CASE WHEN budget_blocked = 0 THEN COALESCE(cached_tokens, 0) ELSE 0 END), 0) AS cachedTokens,
                COALESCE(SUM(CASE WHEN budget_blocked = 0 THEN estimated_cost_yuan ELSE 0 END), 0) AS costYuan
            FROM biz_ai_usage_ledger
            WHERE ledger_date >= #{startDate}
              AND ledger_date <= #{endDate}
            """)
    SummaryAgg selectWindowSummary(@Param("startDate") LocalDate startDate, @Param("endDate") LocalDate endDate);

    @Select("""
            SELECT
                ledger_date AS ledgerDate,
                COALESCE(SUM(CASE WHEN budget_blocked = 0 THEN 1 ELSE 0 END), 0) AS calls,
                COALESCE(SUM(CASE WHEN budget_blocked = 1 THEN 1 ELSE 0 END), 0) AS blockedCalls,
                COALESCE(SUM(CASE WHEN budget_blocked = 0 THEN input_tokens ELSE 0 END), 0) AS inputTokens,
                COALESCE(SUM(CASE WHEN budget_blocked = 0 THEN output_tokens ELSE 0 END), 0) AS outputTokens,
                COALESCE(SUM(CASE WHEN budget_blocked = 0 THEN estimated_cost_yuan ELSE 0 END), 0) AS costYuan
            FROM biz_ai_usage_ledger
            WHERE ledger_date >= #{startDate}
              AND ledger_date <= #{endDate}
            GROUP BY ledger_date
            ORDER BY ledger_date ASC
            """)
    List<DailyAgg> selectDailySeries(@Param("startDate") LocalDate startDate, @Param("endDate") LocalDate endDate);

    @Select("""
            SELECT
                role_code AS groupKey,
                COUNT(*) AS calls,
                COALESCE(SUM(CASE WHEN budget_blocked = 1 THEN 1 ELSE 0 END), 0) AS blockedCalls,
                COALESCE(SUM(CASE WHEN budget_blocked = 0 THEN input_tokens ELSE 0 END), 0) AS inputTokens,
                COALESCE(SUM(CASE WHEN budget_blocked = 0 THEN output_tokens ELSE 0 END), 0) AS outputTokens,
                COALESCE(SUM(CASE WHEN budget_blocked = 0 THEN estimated_cost_yuan ELSE 0 END), 0) AS costYuan
            FROM biz_ai_usage_ledger
            WHERE ledger_date >= #{startDate}
              AND ledger_date <= #{endDate}
            GROUP BY role_code
            ORDER BY costYuan DESC, inputTokens + outputTokens DESC
            """)
    List<GroupAgg> selectByRole(@Param("startDate") LocalDate startDate, @Param("endDate") LocalDate endDate);

    @Select("""
            SELECT
                feature_code AS groupKey,
                COUNT(*) AS calls,
                COALESCE(SUM(CASE WHEN budget_blocked = 1 THEN 1 ELSE 0 END), 0) AS blockedCalls,
                COALESCE(SUM(CASE WHEN budget_blocked = 0 THEN input_tokens ELSE 0 END), 0) AS inputTokens,
                COALESCE(SUM(CASE WHEN budget_blocked = 0 THEN output_tokens ELSE 0 END), 0) AS outputTokens,
                COALESCE(SUM(CASE WHEN budget_blocked = 0 THEN estimated_cost_yuan ELSE 0 END), 0) AS costYuan
            FROM biz_ai_usage_ledger
            WHERE ledger_date >= #{startDate}
              AND ledger_date <= #{endDate}
            GROUP BY feature_code
            ORDER BY costYuan DESC, inputTokens + outputTokens DESC
            """)
    List<GroupAgg> selectByFeature(@Param("startDate") LocalDate startDate, @Param("endDate") LocalDate endDate);

    @Select("""
            SELECT
                model_name AS groupKey,
                MAX(tier_level) AS tierLevel,
                COUNT(*) AS calls,
                COALESCE(SUM(CASE WHEN budget_blocked = 0 AND routed_by_tiering = 1 THEN 1 ELSE 0 END), 0) AS routedCalls,
                COALESCE(SUM(CASE WHEN budget_blocked = 0 THEN input_tokens ELSE 0 END), 0) AS inputTokens,
                COALESCE(SUM(CASE WHEN budget_blocked = 0 THEN output_tokens ELSE 0 END), 0) AS outputTokens,
                COALESCE(SUM(CASE WHEN budget_blocked = 0 THEN estimated_cost_yuan ELSE 0 END), 0) AS costYuan
            FROM biz_ai_usage_ledger
            WHERE ledger_date >= #{startDate}
              AND ledger_date <= #{endDate}
              AND budget_blocked = 0
            GROUP BY model_name
            ORDER BY costYuan DESC, calls DESC
            """)
    List<ModelAgg> selectByModel(@Param("startDate") LocalDate startDate, @Param("endDate") LocalDate endDate);

    @Data
    class SummaryAgg {
        private Long totalCalls;
        private Long allowedCalls;
        private Long blockedCalls;
        private Long routedCalls;
        private Long providerCalls;
        private Long inputTokens;
        private Long outputTokens;
        private Long cachedTokens;
        private BigDecimal costYuan;
    }

    @Data
    class DailyAgg {
        private LocalDate ledgerDate;
        private Long calls;
        private Long blockedCalls;
        private Long inputTokens;
        private Long outputTokens;
        private BigDecimal costYuan;
    }

    @Data
    class GroupAgg {
        private String groupKey;
        private Long calls;
        private Long blockedCalls;
        private Long inputTokens;
        private Long outputTokens;
        private BigDecimal costYuan;
    }

    @Data
    class ModelAgg {
        private String groupKey;
        private String tierLevel;
        private Long calls;
        private Long routedCalls;
        private Long inputTokens;
        private Long outputTokens;
        private BigDecimal costYuan;
    }
}
