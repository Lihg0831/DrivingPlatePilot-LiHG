package com.jiakao.ydt.agent.graph.runtime;

import com.jiakao.ydt.agent.assembly.ChapterSanitizer;
import com.jiakao.ydt.agent.assembly.DeliveryComposer;
import com.jiakao.ydt.agent.assembly.DegradationPolicy;
import com.jiakao.ydt.agent.assembly.FactGate;
import com.jiakao.ydt.agent.assembly.FinalAuthorRetryPolicy;
import com.jiakao.ydt.agent.graph.model.AgentGraphResult;
import com.jiakao.ydt.agent.graph.model.AgentModelCallScope;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder;
import com.jiakao.ydt.agent.model.DrivingAgentResponse;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisResponse;
import com.jiakao.ydt.agent.role.model.RoleAgentCoverage;
import com.jiakao.ydt.agent.role.service.RoleAgentNarrativeTemplates;
import com.jiakao.ydt.agent.role.service.RoleAgentNarrativeVerifier;
import com.jiakao.ydt.dto.AiSource;

import java.util.List;
import java.util.Objects;

/**
 * 结果装配门面（SPEC-06 FR-06-02 / FR-06-05 / T6-3）。
 *
 * <p>保持既有公开契约与静态辅助入口不变，核心职责已收敛至
 * {@link ChapterSanitizer}、{@link FinalAuthorRetryPolicy}、
 * {@link DeliveryComposer}、{@link FactGate} 与 {@link DegradationPolicy}。</p>
 */
public final class AgentGraphResultAssembler {

    /** §10.1.6③ 的出口标签：交付物未通过事实约束。 */
    public static final String DELIVERY_FACT_CONSTRAINT = DegradationPolicy.DELIVERY_FACT_CONSTRAINT;

    /** §12.2 的出口标签：兼容格式化失败（交付物与事实保留）。 */
    public static final String FORMATTER_FAILURE = DegradationPolicy.FORMATTER_FAILURE;

    public static final String DEFAULT_RETRY_INSTRUCTION = FinalAuthorRetryPolicy.DEFAULT_RETRY_INSTRUCTION;
    public static final int RETRY_PREVIOUS_DELIVERY_MAX_CODE_POINTS =
            FinalAuthorRetryPolicy.RETRY_PREVIOUS_DELIVERY_MAX_CODE_POINTS;
    public static final int RETRY_FACT_DIGEST_MAX_CODE_POINTS =
            FinalAuthorRetryPolicy.RETRY_FACT_DIGEST_MAX_CODE_POINTS;

    static final String NOT_A_REPORT_REASON = ChapterSanitizer.NOT_A_REPORT_REASON;
    static final String NOT_A_COMPLETE_REPORT_REASON = ChapterSanitizer.NOT_A_COMPLETE_REPORT_REASON;
    static final int FENCED_LIST_MAX_CHARS = ChapterSanitizer.FENCED_LIST_MAX_CHARS;
    public static final int NON_DELIVERY_REPLY_MAX_CODE_POINTS =
            ChapterSanitizer.NON_DELIVERY_REPLY_MAX_CODE_POINTS;
    public static final String STUDENT_FINAL_SECTION_TITLE = ChapterSanitizer.STUDENT_FINAL_SECTION_TITLE;
    static final int META_REQUEST_MAX_CHARS = ChapterSanitizer.META_REQUEST_MAX_CHARS;

    @FunctionalInterface
    public interface FinalAuthorRetry {
        String regenerate(String factConstraintFeedback, String previousDelivery, String factDigest);

        static FinalAuthorRetry forChatModel(
                TracedChatModel chatModel,
                AgentModelCallScope scope,
                String instruction) {
            return forChatModel(chatModel, scope, instruction, null);
        }

        static FinalAuthorRetry forChatModel(
                TracedChatModel chatModel,
                AgentModelCallScope scope,
                String instruction,
                String systemPrompt) {
            return FinalAuthorRetryPolicy.forChatModel(chatModel, scope, instruction, systemPrompt);
        }
    }

    public record AssemblyRequest(
            AgentGraphResult run,
            AgentTrajectoryRecorder recorder,
            String analysisType,
            RoleAgentFactBundle trustedRoleData,
            RoleAgentNarrativeVerifier.KnowledgeEvidence knowledgeEvidence,
            List<AiSource> sources,
            String trajectorySummary,
            FinalAuthorRetry finalAuthorRetry,
            Integer analysisPeriodDays) {

        public AssemblyRequest(
                AgentGraphResult run,
                AgentTrajectoryRecorder recorder,
                String analysisType,
                RoleAgentFactBundle trustedRoleData,
                RoleAgentNarrativeVerifier.KnowledgeEvidence knowledgeEvidence,
                List<AiSource> sources,
                String trajectorySummary,
                FinalAuthorRetry finalAuthorRetry) {
            this(run, recorder, analysisType, trustedRoleData, knowledgeEvidence, sources,
                    trajectorySummary, finalAuthorRetry, null);
        }

        public AssemblyRequest {
            Objects.requireNonNull(run, "run");
            Objects.requireNonNull(recorder, "recorder");
            Objects.requireNonNull(trustedRoleData, "trustedRoleData");
            knowledgeEvidence = knowledgeEvidence == null
                    ? RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY
                    : knowledgeEvidence;
            sources = List.copyOf(sources == null ? List.of() : sources);
            trajectorySummary = trajectorySummary == null ? "" : trajectorySummary;
            analysisPeriodDays = analysisPeriodDays == null || analysisPeriodDays < 1
                    ? null : analysisPeriodDays;
        }
    }

    public record Assembly(
            AgentGraphResult run,
            AgentCompatibilityFormatter.Narrative narrative,
            boolean retried,
            String factConstraint) {

        public Assembly {
            Objects.requireNonNull(run, "run");
            narrative = narrative == null ? AgentCompatibilityFormatter.Narrative.empty() : narrative;
            factConstraint = factConstraint == null ? "" : factConstraint;
        }

        public boolean deliveryDegraded() {
            return !factConstraint.isBlank();
        }
    }

    private final DeliveryComposer composer;

    public AgentGraphResultAssembler() {
        this(new RoleAgentNarrativeVerifier(), null, new RoleAgentNarrativeTemplates());
    }

    public AgentGraphResultAssembler(
            RoleAgentNarrativeVerifier verifier,
            AgentCompatibilityFormatter formatter) {
        this(verifier, formatter, new RoleAgentNarrativeTemplates());
    }

    public AgentGraphResultAssembler(
            RoleAgentNarrativeVerifier verifier,
            AgentCompatibilityFormatter formatter,
            RoleAgentNarrativeTemplates templates) {
        this.composer = new DeliveryComposer(verifier, formatter, templates);
    }

    public Assembly assemble(AssemblyRequest request) {
        return composer.compose(request);
    }

    public RoleAgentAnalysisResponse attachDelivery(
            RoleAgentAnalysisResponse serverFacts,
            Assembly assembly) {
        return composer.attachDelivery(serverFacts, assembly);
    }

    public DrivingAgentResponse attachDelivery(
            DrivingAgentResponse serverFacts,
            Assembly assembly) {
        return composer.attachDelivery(serverFacts, assembly);
    }

    public static RoleAgentCoverage coverageOf(RoleAgentFactBundle facts) {
        return FactGate.coverage(facts);
    }

    public static String normalizeDeliveryStructure(String raw) {
        return ChapterSanitizer.normalizeDeliveryStructure(raw);
    }

    public static boolean isFencedBareList(String delivery) {
        return ChapterSanitizer.isFencedBareList(delivery);
    }

    public static boolean isCompleteReport(String delivery) {
        return ChapterSanitizer.isCompleteReport(delivery);
    }

    public static boolean endsWithSentenceFinalPunctuation(String text) {
        return ChapterSanitizer.endsWithSentenceFinalPunctuation(text);
    }

    static boolean isNonDeliveryReply(String text) {
        return ChapterSanitizer.isNonDeliveryReply(text);
    }

    public static boolean isMetaRequest(String text) {
        return ChapterSanitizer.isMetaRequest(text);
    }

    static String previousDeliveryBlock(String previousDelivery) {
        return FinalAuthorRetryPolicy.previousDeliveryBlock(previousDelivery);
    }

    public static String factDigestBlock(RoleAgentNarrativeVerifier.DeliveryVocabulary vocabulary) {
        return FinalAuthorRetryPolicy.factDigestBlock(vocabulary);
    }
}
