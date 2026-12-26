package com.jiakao.ydt.ai.history;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.copilot.dto.AiActionCardVO;
import com.jiakao.ydt.dto.AiReviewTrendVO;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

class AiHistoryJsonCodecActionCardsTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final AiHistoryJsonCodec codec = new AiHistoryJsonCodec(objectMapper);

    @Test
    void keepsFlatArrayFormatWhenChartsAndActionCardsAreBothEmpty() {
        String json = codec.writeDataSourcesMetadata(
                List.of("公开驾校信息"), List.of(), List.of(), 16_384, "AI 数据依据");

        assertThat(json).isEqualTo("[\"公开驾校信息\"]");
        assertThat(codec.readStringList(json)).containsExactly("公开驾校信息");
        assertThat(codec.readCharts(json)).isEmpty();
        assertThat(codec.readActionCards(json)).isEmpty();
    }

    @Test
    void roundTripsActionCardsAndChartsWithExactJsonContractKeysIncludingIsBound() throws Exception {
        AiActionCardVO apptCard = AiActionCardVO.appointmentPrefill(
                "练车预约确认卡",
                "核对后点击确认",
                1L,
                "星辰驾校",
                3L,
                "张教练",
                "SUBJECT2",
                "2026-12-27 09:00:00",
                false,
                null,
                List.of("2026-12-27 09:00:00", "2026-12-27 14:00:00", "2026-12-28 09:00:00"),
                List.of(new AiActionCardVO.CoachOption(3L, "张教练", true)),
                "首页 AI 助手快捷预约");

        String json = codec.writeDataSourcesMetadata(
                List.of("个人学车档案"), List.of(), List.of(apptCard), 16_384, "AI 数据依据");

        JsonNode tree = objectMapper.readTree(json);
        assertThat(tree.path("actionCards").get(0).path("coaches").get(0).has("isBound")).isTrue();
        assertThat(tree.path("actionCards").get(0).path("coaches").get(0).path("isBound").asBoolean()).isTrue();
        assertThat(tree.path("actionCards").get(0).path("defaultSubjectType").asText()).isEqualTo("SUBJECT2");

        List<AiActionCardVO> restored = codec.readActionCards(json);
        assertThat(restored).hasSize(1);
        assertThat(restored.get(0).getType()).isEqualTo(AiActionCardVO.TYPE_APPOINTMENT_PREFILL);
        assertThat(restored.get(0).getDefaultCoachId()).isEqualTo(3L);
        assertThat(restored.get(0).getCoaches().get(0).isBound()).isTrue();
    }

    @Test
    void trimsOrDropsActionCardsSilentlyWhenEnvelopeExceeds16KBWithoutThrowing() throws Exception {
        List<AiReviewTrendVO.TrendPoint> sixtyPoints = IntStream.rangeClosed(1, 60)
                .mapToObj(i -> new AiReviewTrendVO.TrendPoint("2026-12-" + i, 12L, 4.85, 4.91, 95.5))
                .toList();
        AiReviewTrendVO bigChart1 = new AiReviewTrendVO(
                "review_trend", "近 365 天学员评价趋势A", "武汉光谷星辰驾校旗舰基地", 365,
                500L, 4.85, 4.91, 95.5, 4L, AiReviewTrendVO.defaultEmptyStars(), sixtyPoints);
        AiReviewTrendVO bigChart2 = new AiReviewTrendVO(
                "review_trend", "近 365 天学员评价趋势B", "武汉东湖示范驾校旗舰基地", 365,
                400L, 4.75, 4.81, 91.5, 8L, AiReviewTrendVO.defaultEmptyStars(), sixtyPoints);

        List<AiActionCardVO.CoachOption> twentyCoaches = IntStream.rangeClosed(1, 20)
                .mapToObj(i -> new AiActionCardVO.CoachOption((long) i, "超长教练名称测试人员编号" + i + "号".repeat(120), i == 1))
                .toList();
        AiActionCardVO bigApptCard = AiActionCardVO.appointmentPrefill(
                "练车预约确认卡", "说明".repeat(400), 1L, "超长驾校名".repeat(200),
                1L, "教练1", "SUBJECT2", "2026-12-27 09:00:00", false, null,
                List.of("2026-12-27 09:00:00", "2026-12-27 14:00:00", "2026-12-28 09:00:00"),
                twentyCoaches, "备注".repeat(400));
        AiActionCardVO bigCompareCard = AiActionCardVO.schoolCompare(
                "对比卡", "副标题",
                List.of(new AiActionCardVO.SchoolOption(
                        1L, "驾校A", "武汉", BigDecimal.valueOf(3200), BigDecimal.valueOf(3500),
                        BigDecimal.valueOf(4.9), 20L, List.of("教学耐心"), List.of(), "总结".repeat(1500))));

        // Confirm raw uncompressed size truly exceeds 16_384 chars while the 2 charts alone fit under 16_384
        int chartsOnlyLen = codec.writeDataSourcesAndCharts(
                List.of("公开教练与学员评价"), List.of(bigChart1, bigChart2), 16_384, "AI 数据依据").length();
        int rawCardsLen = objectMapper.writeValueAsString(List.of(bigApptCard, bigCompareCard)).length();
        assertThat(chartsOnlyLen).isLessThan(16_384);
        assertThat(chartsOnlyLen + rawCardsLen).isGreaterThan(16_384);

        // Must never throw BusinessException; stays <= 16_384 and preserves labels + both charts
        assertThatCode(() -> {
            String safe16k = codec.writeDataSourcesMetadata(
                    List.of("公开教练与学员评价"),
                    List.of(bigChart1, bigChart2),
                    List.of(bigApptCard, bigCompareCard),
                    16_384,
                    "AI 数据依据");
            assertThat(safe16k).isNotNull();
            assertThat(safe16k.length()).isLessThanOrEqualTo(16_384);
            assertThat(codec.readStringList(safe16k)).containsExactly("公开教练与学员评价");
            assertThat(codec.readCharts(safe16k)).hasSize(2);
            assertThat(codec.readActionCards(safe16k)).isEmpty();
        }).doesNotThrowAnyException();

        // Compactable case: 20 coaches pushed slightly over 16_384 gets trimmed to top 5 coaches and still fits
        List<AiActionCardVO.CoachOption> moderatelyLongCoaches = IntStream.rangeClosed(1, 20)
                .mapToObj(i -> new AiActionCardVO.CoachOption((long) i, "教练" + i + "号".repeat(180), i == 1))
                .toList();
        AiActionCardVO trimmableApptCard = AiActionCardVO.appointmentPrefill(
                "练车预约确认卡", "核对后确认", 1L, "星辰驾校",
                1L, "教练1", "SUBJECT2", "2026-12-27 09:00:00", false, null,
                List.of("2026-12-27 09:00:00", "2026-12-27 14:00:00", "2026-12-28 09:00:00"),
                moderatelyLongCoaches, "首页 AI 助手快捷预约");
        String trimmed = codec.writeDataSourcesMetadata(
                List.of("个人学车档案"), List.of(bigChart1, bigChart2), List.of(trimmableApptCard), 16_384, "AI 数据依据");
        assertThat(trimmed).isNotNull();
        assertThat(trimmed.length()).isLessThanOrEqualTo(16_384);
        assertThat(codec.readCharts(trimmed)).hasSize(2);
        assertThat(codec.readActionCards(trimmed)).hasSize(1);
        assertThat(codec.readActionCards(trimmed).get(0).getCoaches()).hasSize(5);
    }
}
