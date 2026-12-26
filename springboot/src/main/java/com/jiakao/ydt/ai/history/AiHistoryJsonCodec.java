package com.jiakao.ydt.ai.history;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.copilot.dto.AiActionCardVO;
import com.jiakao.ydt.dto.AiReviewTrendVO;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Component
public class AiHistoryJsonCodec {

    private static final int MAX_AGENT_RESULT_CHARS = 1_048_576;
    private static final int MAX_AGENT_TRAJECTORY_CHARS = 1_048_576;

    private final ObjectMapper objectMapper;

    public AiHistoryJsonCodec(ObjectMapper objectMapper) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
    }

    public String writeSources(Object value) {
        return write(value, 131_072, "AI 来源");
    }

    public String writeStringList(List<String> values, int maxChars, String label) {
        if (values == null || values.isEmpty()) {
            return null;
        }
        List<String> cleaned = values.stream()
                .filter(Objects::nonNull)
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
        if (cleaned.isEmpty()) {
            return null;
        }
        return write(cleaned, maxChars, label);
    }

    public List<String> readStringList(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            JsonNode node = objectMapper.readTree(json);
            if (node == null) {
                return List.of();
            }
            JsonNode arrayNode = node.isArray() ? node : (node.isObject() ? node.path("labels") : null);
            if (arrayNode == null || !arrayNode.isArray()) {
                return List.of();
            }
            List<String> out = new ArrayList<>();
            for (JsonNode item : arrayNode) {
                if (item != null && item.isTextual()) {
                    String text = item.asText("").trim();
                    if (!text.isEmpty()) {
                        out.add(text);
                    }
                }
            }
            return List.copyOf(out);
        } catch (JsonProcessingException | RuntimeException ignored) {
            return List.of();
        }
    }

    public String writeDataSourcesAndCharts(
            List<String> dataSources,
            List<AiReviewTrendVO> charts,
            int maxChars,
            String label) {
        return writeDataSourcesMetadata(dataSources, charts, List.of(), maxChars, label);
    }

    /**
     * Serializes {@code dataSources}, optional inline {@code charts}, and optional {@code actionCards}
     * into {@code biz_ai_message.data_sources_json}.
     *
     * <p>When both {@code charts} and {@code actionCards} are empty, keeps the legacy flat JSON array
     * format for full backwards compatibility. When the envelope exceeds {@code maxChars} (16KB),
     * gracefully trims or drops {@code actionCards} (never throwing an exception that would break
     * main exchange persistence).</p>
     */
    public String writeDataSourcesMetadata(
            List<String> dataSources,
            List<AiReviewTrendVO> charts,
            List<AiActionCardVO> actionCards,
            int maxChars,
            String label) {
        List<AiReviewTrendVO> cleanedCharts = charts == null
                ? List.of()
                : charts.stream().filter(Objects::nonNull).toList();
        List<AiActionCardVO> cleanedCards = actionCards == null
                ? List.of()
                : actionCards.stream().filter(Objects::nonNull).limit(2).toList();
        if (cleanedCharts.isEmpty() && cleanedCards.isEmpty()) {
            return writeStringList(dataSources, maxChars, label);
        }
        List<String> cleanedLabels = dataSources == null
                ? List.of()
                : dataSources.stream()
                        .filter(Objects::nonNull)
                        .map(String::trim)
                        .filter(s -> !s.isEmpty())
                        .toList();

        // 1) Try full envelope (labels + charts + actionCards)
        String candidate = trySerializeEnvelope(cleanedLabels, cleanedCharts, cleanedCards);
        if (candidate != null && candidate.length() <= maxChars) {
            return candidate;
        }

        // 2) If oversized and actionCards exist, try compacting cards first (trim coaches / summary)
        if (!cleanedCards.isEmpty()) {
            List<AiActionCardVO> compacted = cleanedCards.stream().map(this::compactActionCard).toList();
            candidate = trySerializeEnvelope(cleanedLabels, cleanedCharts, compacted);
            if (candidate != null && candidate.length() <= maxChars) {
                return candidate;
            }
            if (compacted.size() > 1) {
                candidate = trySerializeEnvelope(cleanedLabels, cleanedCharts, List.of(compacted.get(0)));
                if (candidate != null && candidate.length() <= maxChars) {
                    return candidate;
                }
            }
        }

        // 3) Drop actionCards completely so charts + labels persist without breaking appendExchange
        if (!cleanedCharts.isEmpty()) {
            candidate = trySerializeEnvelope(cleanedLabels, cleanedCharts, List.of());
            if (candidate != null && candidate.length() <= maxChars) {
                return candidate;
            }
        }

        // 4) Final safe degradation: keep labels only (or null if even labels overflow)
        if (cleanedLabels.isEmpty()) {
            return null;
        }
        try {
            String flat = objectMapper.writeValueAsString(cleanedLabels);
            return flat.length() <= maxChars ? flat : null;
        } catch (JsonProcessingException ignored) {
            return null;
        }
    }

    public List<AiActionCardVO> readActionCards(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            JsonNode node = objectMapper.readTree(json);
            if (node == null || !node.isObject()) {
                return List.of();
            }
            JsonNode cardsNode = node.path("actionCards");
            if (!cardsNode.isArray()) {
                return List.of();
            }
            List<AiActionCardVO> out = new ArrayList<>();
            var reader = objectMapper.readerFor(AiActionCardVO.class)
                    .without(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
            for (JsonNode item : cardsNode) {
                if (item == null || !item.isObject()) {
                    continue;
                }
                try {
                    AiActionCardVO parsed = reader.readValue(item);
                    if (parsed != null && parsed.getType() != null && !parsed.getType().isBlank()) {
                        out.add(parsed);
                        if (out.size() >= 2) {
                            break;
                        }
                    }
                } catch (IOException | RuntimeException ignored) {
                    // Skip malformed historical card rather than breaking message page load.
                }
            }
            return List.copyOf(out);
        } catch (JsonProcessingException | RuntimeException ignored) {
            return List.of();
        }
    }

    private String trySerializeEnvelope(
            List<String> labels,
            List<AiReviewTrendVO> charts,
            List<AiActionCardVO> cards) {
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("labels", labels);
        if (!charts.isEmpty()) {
            envelope.put("charts", charts);
        }
        if (!cards.isEmpty()) {
            envelope.put("actionCards", cards);
        }
        try {
            return objectMapper.writeValueAsString(envelope);
        } catch (JsonProcessingException ignored) {
            return null;
        }
    }

    private AiActionCardVO compactActionCard(AiActionCardVO card) {
        if (AiActionCardVO.TYPE_APPOINTMENT_PREFILL.equals(card.getType())) {
            List<AiActionCardVO.CoachOption> trimmedCoaches = card.getCoaches() == null
                    ? List.of()
                    : card.getCoaches().stream().limit(5).toList();
            return AiActionCardVO.appointmentPrefill(
                    card.getTitle(),
                    card.getSubtitle(),
                    card.getSchoolId(),
                    card.getSchoolName(),
                    card.getDefaultCoachId(),
                    card.getDefaultCoachName(),
                    card.getDefaultSubjectType(),
                    card.getSuggestedTime(),
                    Boolean.TRUE.equals(card.getHasConflict()),
                    card.getConflictReason(),
                    card.getCandidateSlots(),
                    trimmedCoaches,
                    card.getDefaultRemark());
        }
        if (AiActionCardVO.TYPE_SCHOOL_COMPARE.equals(card.getType()) && card.getSchools() != null) {
            List<AiActionCardVO.SchoolOption> trimmedSchools = card.getSchools().stream()
                    .limit(3)
                    .map(s -> new AiActionCardVO.SchoolOption(
                            s.schoolId(), s.name(), s.city(), s.priceC1(), s.priceC2(),
                            s.ratingAvg(), s.ratingCount(), s.pros(), s.cons(), ""))
                    .toList();
            return AiActionCardVO.schoolCompare(card.getTitle(), card.getSubtitle(), trimmedSchools);
        }
        return card;
    }

    public List<AiReviewTrendVO> readCharts(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            JsonNode node = objectMapper.readTree(json);
            if (node == null || !node.isObject()) {
                return List.of();
            }
            JsonNode chartsNode = node.path("charts");
            if (!chartsNode.isArray()) {
                return List.of();
            }
            List<AiReviewTrendVO> out = new ArrayList<>();
            var reader = objectMapper.readerFor(AiReviewTrendVO.class)
                    .without(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
            for (JsonNode item : chartsNode) {
                if (item == null || !item.isObject()) {
                    continue;
                }
                try {
                    AiReviewTrendVO parsed = reader.readValue(item);
                    if (parsed != null) {
                        out.add(parsed);
                    }
                } catch (IOException | RuntimeException ignored) {
                    // Skip malformed historical chart item rather than breaking message page load.
                }
            }
            return List.copyOf(out);
        } catch (JsonProcessingException | RuntimeException ignored) {
            return List.of();
        }
    }

    public String writeAgentRequest(Object value) {
        return write(value, 32_768, "Agent 请求");
    }

    public String writeAgentResult(Object value) {
        return write(value, MAX_AGENT_RESULT_CHARS, "Agent 结果");
    }

    /**
     * 结果载荷 + 可选的图编排摘要，写在<strong>同一个</strong> JSON 对象里（设计 §8.3 的响应形状：
     * {@code delivery} 与 {@code orchestration} 并列）。
     *
     * <p>这样 {@code orchestration} 就有了一个忠实的写入者：它是运行结束时那个
     * {@code AgentOrchestration} 实例本身，而不是读者从轨迹里重新推出来的第二份真相
     * （{@code guardrailTripped}/{@code degradedReason} 在轨迹事件里没有对应字段，推导必然是编造）。
     * 旧历史行没有这个键，读取时按空态处理。</p>
     */
    public String writeAgentResult(Object value, Object orchestration) {
        if (orchestration == null) {
            return writeAgentResult(value);
        }
        JsonNode result;
        JsonNode summary;
        try {
            result = objectMapper.valueToTree(value);
            summary = objectMapper.valueToTree(orchestration);
        } catch (IllegalArgumentException error) {
            throw new BusinessException("Agent 结果序列化失败");
        }
        if (result instanceof ObjectNode object) {
            object.set("orchestration", summary);
        } else {
            // 结果不是对象（缺字段的调用方缺陷）：把编排摘要单独成对象，绝不静默丢弃它。
            ObjectNode wrapper = objectMapper.createObjectNode();
            wrapper.set("result", result);
            wrapper.set("orchestration", summary);
            result = wrapper;
        }
        try {
            String json = objectMapper.writeValueAsString(result);
            if (json.length() > MAX_AGENT_RESULT_CHARS) {
                throw new BusinessException("Agent 结果超过存储上限");
            }
            return json;
        } catch (JsonProcessingException error) {
            throw new BusinessException("Agent 结果序列化失败");
        }
    }

    public String writeToolTrace(Object value) {
        return write(value, 131_072, "Tool 轨迹");
    }

    /**
     * 图轨迹事件数组（已由 {@code AgentTrajectoryRecorder} 脱敏）。
     *
     * <p>上限与 {@code Agent 结果} 同级：一次 24 次模型调用的运行约 20 KB，1 MiB 留足余量，
     * 同时仍然是一个有界写入（列本身是 {@code mediumtext}）。</p>
     */
    public String writeTrajectory(Object value) {
        return write(value, MAX_AGENT_TRAJECTORY_CHARS, "Agent 轨迹");
    }

    public JsonNode readTree(String value, String label) {
        if (value == null || value.isBlank()) {
            return NullNode.getInstance();
        }
        try {
            return objectMapper.readTree(value);
        } catch (JsonProcessingException error) {
            throw new BusinessException(label + "无法解析");
        }
    }

    /**
     * 把历史 JSON 节点绑回一个类型化记录。
     *
     * <p>读取时<strong>忽略未知字段</strong>：历史行可能由更早或更晚的构建写入，新增字段不能
     * 让旧行变得不可读（{@code FAIL_ON_UNKNOWN_PROPERTIES} 只对"写进来的是什么"有意义，
     * 对"以后还能不能读出来"是有害的）。这里走 {@link ObjectMapper#readerFor} 的一次性 reader，
     * 因此不改动共享 mapper 的配置。</p>
     */
    public <T> T readObject(JsonNode node, Class<T> type, String label) {
        if (node == null || node.isNull()) {
            return null;
        }
        try {
            return objectMapper.readerFor(type)
                    .without(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                    .readValue(node);
        } catch (IOException | IllegalArgumentException error) {
            throw new BusinessException(label + "无法解析");
        }
    }

    private String write(Object value, int maxChars, String label) {
        try {
            String json = objectMapper.writeValueAsString(value);
            if (json.length() > maxChars) {
                throw new BusinessException(label + "超过存储上限");
            }
            return json;
        } catch (JsonProcessingException error) {
            throw new BusinessException(label + "序列化失败");
        }
    }
}
