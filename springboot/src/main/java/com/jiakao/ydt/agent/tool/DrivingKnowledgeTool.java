package com.jiakao.ydt.agent.tool;

import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.rag.dto.RagSearchItem;
import com.jiakao.ydt.rag.dto.RagSearchRequest;
import com.jiakao.ydt.rag.dto.RagSearchResponse;
import com.jiakao.ydt.rag.service.RagSearchService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * The only Agent path to the RAG service.
 */
@Component
public class DrivingKnowledgeTool implements DrivingAgentTool {

    public static final String NAME = "KNOWLEDGE_SEARCH";
    private static final Logger log = LoggerFactory.getLogger(DrivingKnowledgeTool.class);
    private final RagSearchService ragSearchService;

    public DrivingKnowledgeTool(RagSearchService ragSearchService) {
        this.ragSearchService = ragSearchService;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public Result execute(DrivingAgentToolContext context) {
        Integer subject = context.request().subject();
        if (!Integer.valueOf(1).equals(subject) && !Integer.valueOf(4).equals(subject)) {
            throw new BusinessException("subject 只能是 1 或 4");
        }
        String query = value(context.inputs().get("query"));
        if (query == null) {
            query = value(context.request().goal());
        }
        if (query == null) {
            query = "科目" + subject + "理论练习重点和易错知识";
        }
        int topK = context.request().topK() == null ? 3 : context.request().topK();
        if (topK < 1 || topK > 10) {
            throw new BusinessException("topK 必须在 1 到 10 之间");
        }
        try {
            RagSearchResponse response = ragSearchService.search(new RagSearchRequest(query, subject, topK));
            if (response == null) {
                return unavailable("RAG_EMPTY_RESPONSE");
            }
            List<RagSearchItem> items = response.items() == null ? List.of() : response.items();
            return new Result(items, true, items.isEmpty() ? "NO_HITS" : "READY");
        } catch (BusinessException e) {
            String message = e.getMessage() == null ? "" : e.getMessage();
            String status = message.contains("RAG 功能未启用") ? "RAG_DISABLED" : "RAG_FAILED";
            log.warn("ai_agent_rag status={} errorType={}", status, e.getClass().getSimpleName());
            return unavailable(status);
        } catch (RuntimeException e) {
            log.warn("ai_agent_rag status=RAG_UNAVAILABLE errorType={}",
                    e.getClass().getSimpleName());
            return unavailable("RAG_UNAVAILABLE");
        }
    }

    private String value(Object raw) {
        if (raw == null) {
            return null;
        }
        String value = String.valueOf(raw).trim();
        return value.isEmpty() ? null : value;
    }

    private static Result unavailable(String status) {
        return new Result(List.of(), false, status);
    }

    public record Result(List<RagSearchItem> items, boolean available, String status) {
        public Result(List<RagSearchItem> items) {
            this(items, true, items == null || items.isEmpty() ? "NO_HITS" : "READY");
        }

        public Result {
            items = List.copyOf(items == null ? List.of() : items);
            status = status == null || status.isBlank() ? "UNKNOWN" : status;
        }
    }
}
