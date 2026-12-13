package com.jiakao.ydt.agent.graph.prompt;

import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.prompt.Prompt;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * SPEC-04 FR-04-03 / §10.2：稳定前缀缓存（Prompt Cache）构造器。
 *
 * <p>严格将提示词拆分为两部分：</p>
 * <ol>
 *   <li>{@code staticSystemPrefix}（静态稳定前缀）：共享写作契约 + 角色定义 + 输出 JSON Schema，
 *       不含任何时间戳、运行 ID 或单次请求数值，确保同角色跨请求字节级一致以最大化 Context Cache 命中；</li>
 *   <li>{@code dynamicUserSuffix}（动态运行后缀）：本次确定性取证事实、条件 RAG 知识证据、
 *       用户关注点/周期、数据截止点及降级说明。</li>
 * </ol>
 */
public final class StablePrefixPromptBuilder {

    public record BuildRequest(
            String contractVersion,
            String roleDefinition,
            List<String> sharedWritingContract,
            String outputJsonSchema,
            String userFocusOrGoal,
            String periodDescription,
            String dataCutoff,
            String scopeNote,
            Map<String, Object> deterministicFacts,
            String conditionalRagEvidence,
            String degradeOrAlertNote) {

        public BuildRequest {
            Objects.requireNonNull(roleDefinition, "roleDefinition");
            sharedWritingContract = sharedWritingContract == null ? List.of() : List.copyOf(sharedWritingContract);
            deterministicFacts = deterministicFacts == null ? Map.of() : deterministicFacts;
        }
    }

    public record StablePrefixPrompt(
            String staticSystemPrefix,
            String dynamicUserSuffix,
            String prefixHash,
            String contractVersion) {

        public Prompt toSpringPrompt() {
            return new Prompt(List.of(
                    new SystemMessage(staticSystemPrefix),
                    new UserMessage(dynamicUserSuffix)));
        }
    }

    public StablePrefixPrompt build(BuildRequest request) {
        Objects.requireNonNull(request, "request");

        String staticPrefix = buildStaticSystemPrefix(request);
        String dynamicSuffix = buildDynamicUserSuffix(request);
        String prefixHash = sha256Hex(staticPrefix);

        return new StablePrefixPrompt(
                staticPrefix,
                dynamicSuffix,
                prefixHash,
                request.contractVersion());
    }

    private static String buildStaticSystemPrefix(BuildRequest request) {
        StringBuilder sb = new StringBuilder();
        sb.append("[角色定义]\n").append(request.roleDefinition().trim()).append("\n\n");

        if (!request.sharedWritingContract().isEmpty()) {
            sb.append("[共享写作契约");
            if (request.contractVersion() != null && !request.contractVersion().isBlank()) {
                sb.append(' ').append(request.contractVersion().trim());
            }
            sb.append("]\n");
            for (String rule : request.sharedWritingContract()) {
                if (rule != null && !rule.isBlank()) {
                    sb.append(rule.trim()).append('\n');
                }
            }
            sb.append('\n');
        }

        if (request.outputJsonSchema() != null && !request.outputJsonSchema().isBlank()) {
            sb.append("[输出结构 Schema]\n").append(request.outputJsonSchema().trim()).append('\n');
        }
        return sb.toString().trim();
    }

    private static String buildDynamicUserSuffix(BuildRequest request) {
        StringBuilder sb = new StringBuilder();
        appendBlock(sb, "用户关注点", request.userFocusOrGoal());
        appendBlock(sb, "分析范围", request.periodDescription());
        appendBlock(sb, "数据截止时间", request.dataCutoff());
        appendBlock(sb, "权限与数据边界", request.scopeNote());

        if (!request.deterministicFacts().isEmpty()) {
            sb.append("### 服务端确定性事实（严禁自行计算或改写数值）\n");
            for (Map.Entry<String, Object> entry : request.deterministicFacts().entrySet()) {
                sb.append("- ").append(entry.getKey()).append(": ")
                        .append(entry.getValue() == null ? "暂无记录" : String.valueOf(entry.getValue()))
                        .append('\n');
            }
            sb.append('\n');
        }

        appendBlock(sb, "条件检索知识证据", request.conditionalRagEvidence());
        appendBlock(sb, "告警或降级说明", request.degradeOrAlertNote());
        return sb.toString().trim();
    }

    private static void appendBlock(StringBuilder sb, String heading, String content) {
        if (content != null && !content.isBlank()) {
            sb.append("### ").append(heading).append('\n')
                    .append(content.trim()).append("\n\n");
        }
    }

    private static String sha256Hex(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", ex);
        }
    }
}
