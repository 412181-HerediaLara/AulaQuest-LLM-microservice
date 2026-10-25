package ar.edu.utn.frc.tup.piv.llm.compat.chat;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import ar.edu.utn.frc.tup.piv.llm.compat.chat.LlmCategory;
import ar.edu.utn.frc.tup.piv.llm.compat.chat.LlmDecision;
import ar.edu.utn.frc.tup.piv.llm.compat.chat.LlmSeverity;
import java.util.UUID;

/**
 * Response body from {@code POST /api/llm/moderation/v1/decisions}.
 *
 * <p>Valid combinations (contract §3.3):
 * <ul>
 *   <li>{@code ALLOW} + {@code LOW} + {@code category=null}</li>
 *   <li>{@code BLOCK} + {@code MEDIUM} + {@code category≠null}</li>
 *   <li>{@code BLOCK} + {@code HIGH} + {@code category≠null}</li>
 *   <li>{@code PENDING} + {@code severity=null} + {@code category=null}</li>
 * </ul>
 *
 * @param decision final verdict for the candidate message.
 * @param severity how serious the violation is; {@code null} with PENDING.
 * @param category content category; {@code null} with ALLOW and PENDING.
 * @param decisionId opaque decision identifier. Always present.
 * @param classifierUsed text id of the provider used; {@code null} with PENDING.
 * @param latencyMs time the evaluation took in milliseconds.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record LlmModerationResponse(
        @JsonProperty("decision") LlmDecision decision,
        @JsonProperty("severity") LlmSeverity severity,
        @JsonProperty("category") LlmCategory category,
        @JsonProperty("decision_id") UUID decisionId,
        @JsonProperty("classifier_used") String classifierUsed,
        @JsonProperty("latency_ms") long latencyMs
) {
}
