package com.jiakao.ydt.agent.assembly;

import com.jiakao.ydt.agent.graph.model.AgentModelCallScope;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphResultAssembler;
import com.jiakao.ydt.agent.graph.runtime.TracedChatModel;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.service.RoleAgentNarrativeVerifier;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * 最终作者单次修订重试策略（SPEC-06 FR-06-02 / §7）。
 *
 * <p>集中维护重试提示词模板、可引用事实摘要块、上一版原文块、结构化重试调用缝，
 * 以及重试产物接受/拼接判据。</p>
 */
public final class FinalAuthorRetryPolicy {

    public static final String DEFAULT_RETRY_INSTRUCTION = """
            上一版交付物未通过服务端事实约束：{factConstraint}
            请以下面提供的上一版交付物原文为基础逐行修订：只引用服务端事实中出现过的姓名、数字与状态，
            删除写入类业务动作，保留原有结构与篇幅，重新输出一份完整交付物。
            所有"建议/下一步"只能写成**只读动作**：复核、核对、确认、观察、记录、评估、排查、比对、留档。
            严禁写成写操作祈使句——不得出现"（重新）分配…""审批…""调整…""重新安排…""通知…""发送…"这类
            让人去改数据的说法；要提同一件事就写成复核口径（例如"复核排班与教练负荷记录"）。
            严禁用示例/占位数据充数：不得出现"张三""李四""王五""某某"这类示例姓名，
            不得出现"20240510"这类示例编号或日期，也不要把上面约束里引用的那一行原样写回来。
            包含不合格数据的行必须**整行删除**，而不是保留占位内容；宁可少写一行，也不要示例数据。
            如果没有提供上一版原文，就按上面的约束重新输出一份完整交付物。""";

    public static final int RETRY_PREVIOUS_DELIVERY_MAX_CODE_POINTS = 4_000;
    public static final int RETRY_FACT_DIGEST_MAX_CODE_POINTS = 600;

    static final String RETRY_PREVIOUS_DELIVERY_HEADER = "以下是需要你修订的上一版交付物原文（原样提供）：";
    static final String RETRY_PREVIOUS_DELIVERY_FOOTER = "（上一版交付物原文结束）";
    static final String RETRY_PREVIOUS_DELIVERY_TRUNCATED = "（原文过长，已截断，仅保留前 %d 个字符）";

    static final int RETRY_FACT_DIGEST_NUMBERS_MAX_CODE_POINTS = 320;
    static final int RETRY_FACT_DIGEST_NAMES_MAX_CODE_POINTS = 140;
    static final int RETRY_FACT_DIGEST_STATUSES_MAX_CODE_POINTS = 90;

    static final String RETRY_FACT_DIGEST_HEADER =
            "以下是本次运行的服务端事实摘要：你只能引用其中列出的数字、姓名与状态标签；"
                    + "数字必须原样照抄，不要自行相加、相除、换算或四舍五入（百分号与千分位不影响判定）。";
    static final String RETRY_FACT_DIGEST_FOOTER = "（服务端事实摘要结束）";
    static final String RETRY_FACT_DIGEST_NUMBERS_LABEL = "可引用的数字：";
    static final String RETRY_FACT_DIGEST_NAMES_LABEL = "可引用的姓名/名称：";
    static final String RETRY_FACT_DIGEST_STATUSES_LABEL = "可引用的状态标签：";
    static final String RETRY_FACT_DIGEST_TRUNCATED = "…（清单过长，已截断）";

    private static final String LINE_SEPARATOR = System.lineSeparator();

    private FinalAuthorRetryPolicy() {
    }

    public static AgentGraphResultAssembler.FinalAuthorRetry forChatModel(
            TracedChatModel chatModel,
            AgentModelCallScope scope,
            String instruction,
            String systemPrompt) {
        Objects.requireNonNull(chatModel, "chatModel");
        Objects.requireNonNull(scope, "scope");
        String template = instruction == null || instruction.isBlank()
                ? DEFAULT_RETRY_INSTRUCTION : instruction;
        boolean withSystem = systemPrompt != null && !systemPrompt.isBlank();
        return (feedback, previousDelivery, factDigest) -> {
            try {
                String userText = template.replace("{factConstraint}", feedback);
                String revision = previousDeliveryBlock(previousDelivery);
                List<Message> messages = new ArrayList<>(4);
                if (withSystem) {
                    messages.add(new SystemMessage(systemPrompt));
                }
                messages.add(new UserMessage(userText));
                if (factDigest != null && !factDigest.isBlank()) {
                    messages.add(new UserMessage(factDigest));
                }
                if (!revision.isEmpty()) {
                    messages.add(new UserMessage(revision));
                }
                ChatResponse response = chatModel.call(new Prompt(messages), scope);
                if (response == null || response.getResult() == null
                        || response.getResult().getOutput() == null) {
                    return "";
                }
                String text = response.getResult().getOutput().getText();
                return text == null ? "" : text;
            } catch (RuntimeException failure) {
                return "";
            }
        };
    }

    public static String previousDeliveryBlock(String previousDelivery) {
        String text = previousDelivery == null ? "" : previousDelivery;
        if (text.isBlank()) {
            return "";
        }
        String bounded = bound(text, RETRY_PREVIOUS_DELIVERY_MAX_CODE_POINTS);
        StringBuilder block = new StringBuilder(RETRY_PREVIOUS_DELIVERY_HEADER);
        block.append(LINE_SEPARATOR).append(bounded);
        if (bounded.length() < text.length()) {
            block.append(LINE_SEPARATOR).append(String.format(
                    RETRY_PREVIOUS_DELIVERY_TRUNCATED, RETRY_PREVIOUS_DELIVERY_MAX_CODE_POINTS));
        }
        return block.append(LINE_SEPARATOR).append(RETRY_PREVIOUS_DELIVERY_FOOTER).toString();
    }

    public static String factDigestBlock(RoleAgentNarrativeVerifier.DeliveryVocabulary vocabulary) {
        if (vocabulary == null || vocabulary.isEmpty()) {
            return "";
        }
        int budget = RETRY_FACT_DIGEST_MAX_CODE_POINTS
                - codePoints(RETRY_FACT_DIGEST_HEADER) - codePoints(RETRY_FACT_DIGEST_FOOTER)
                - LINE_SEPARATOR.length() * 2;
        StringBuilder body = new StringBuilder();
        budget -= appendFactDigestSection(body, RETRY_FACT_DIGEST_NUMBERS_LABEL, vocabulary.numbers(),
                Math.min(budget, RETRY_FACT_DIGEST_NUMBERS_MAX_CODE_POINTS));
        budget -= appendFactDigestSection(body, RETRY_FACT_DIGEST_NAMES_LABEL, vocabulary.names(),
                Math.min(budget, RETRY_FACT_DIGEST_NAMES_MAX_CODE_POINTS));
        appendFactDigestSection(body, RETRY_FACT_DIGEST_STATUSES_LABEL, vocabulary.statuses(), budget);
        return RETRY_FACT_DIGEST_HEADER + LINE_SEPARATOR + body + RETRY_FACT_DIGEST_FOOTER;
    }

    public static String feedback(String violation) {
        return "交付物未通过事实约束：" + violation
                + "。请只引用服务端事实中出现过的姓名、数字与状态，删除写入类业务动作后重新生成。";
    }

    public static String retryOnce(
            AgentGraphResultAssembler.FinalAuthorRetry retry,
            String violation,
            String previousDelivery,
            String factDigest) {
        if (retry == null) {
            return "";
        }
        try {
            String reply = retry.regenerate(feedback(violation), previousDelivery, factDigest);
            return reply == null ? "" : reply;
        } catch (RuntimeException failure) {
            return "";
        }
    }

    public static boolean isAcceptableRetry(
            RoleAgentNarrativeVerifier verifier,
            String retryDelivery,
            String originalDelivery,
            RoleAgentFactBundle facts,
            RoleAgentNarrativeVerifier.KnowledgeEvidence knowledge,
            Integer analysisPeriodDays,
            boolean studentGraph) {
        if (retryDelivery == null || retryDelivery.isBlank()) {
            return false;
        }
        if (ChapterSanitizer.isFencedBareList(retryDelivery)) {
            return false;
        }
        if (studentGraph && !ChapterSanitizer.isCompleteReport(retryDelivery)) {
            return false;
        }
        String retryViolation = verifier.deliveryViolation(
                retryDelivery, facts, knowledge, analysisPeriodDays);
        if (isShorterThanOriginal(retryDelivery, originalDelivery)) {
            return retryViolation.isEmpty() && !ChapterSanitizer.isNonDeliveryReply(retryDelivery);
        }
        return retryViolation.isEmpty();
    }

    public static boolean joinsDelivery(
            String originalDelivery,
            String retryDelivery,
            String retryViolation) {
        return !retryViolation.isBlank()
                && !ChapterSanitizer.isMetaRequest(retryDelivery)
                && !ChapterSanitizer.isFencedBareList(retryDelivery)
                && !isShorterThanOriginal(retryDelivery, originalDelivery);
    }

    public static String joinProduced(String first, String second) {
        String left = first == null ? "" : first;
        String right = second == null ? "" : second;
        if (right.isBlank()) {
            return left;
        }
        if (left.isBlank()) {
            return right;
        }
        return left + LINE_SEPARATOR + right;
    }

    public static boolean isShorterThanOriginal(String retryDelivery, String originalDelivery) {
        return originalDelivery != null && !originalDelivery.isBlank()
                && retryDelivery.codePointCount(0, retryDelivery.length())
                < originalDelivery.codePointCount(0, originalDelivery.length());
    }

    private static int appendFactDigestSection(
            StringBuilder body,
            String label,
            List<String> items,
            int budget) {
        if (items == null || items.isEmpty() || budget <= codePoints(label)) {
            return 0;
        }
        StringBuilder section = new StringBuilder(label);
        int used = codePoints(label);
        boolean truncated = false;
        for (String item : items) {
            if (item == null || item.isBlank()) {
                continue;
            }
            int cost = codePoints(item) + 1;
            if (used + cost > budget) {
                truncated = true;
                break;
            }
            section.append(item).append(' ');
            used += cost;
        }
        if (truncated) {
            section.append(RETRY_FACT_DIGEST_TRUNCATED);
            used += codePoints(RETRY_FACT_DIGEST_TRUNCATED);
        }
        body.append(section).append(LINE_SEPARATOR);
        return used + LINE_SEPARATOR.length();
    }

    private static int codePoints(String value) {
        return value == null ? 0 : value.codePointCount(0, value.length());
    }

    private static String bound(String value, int maxCodePoints) {
        String text = value == null ? "" : value;
        return text.codePointCount(0, text.length()) <= maxCodePoints
                ? text
                : text.substring(0, text.offsetByCodePoints(0, maxCodePoints));
    }
}
