package ar.edu.utn.frc.tup.piv.llm.compat.chat;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import ar.edu.utn.frc.tup.piv.llm.compat.chat.LlmCategory;
import ar.edu.utn.frc.tup.piv.llm.compat.chat.LlmDecision;
import ar.edu.utn.frc.tup.piv.llm.compat.chat.LlmSeverity;
import java.time.Instant;
import java.util.UUID;

/**
 * Payload of the MODERATION_DECISION_RESOLVED Kafka event emitted by llm-service.
 *
 * @param messageId chat message identifier.
 * @param decision final verdict (ALLOW or BLOCK).
 * @param severity violation severity (LOW, MEDIUM, HIGH).
 * @param category content category (null with ALLOW).
 * @param decisionId opaque decision identifier.
 * @param resolvedAt resolution timestamp in UTC.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record LlmDecisionResolvedPayload(
        @JsonProperty("message_id") @JsonAlias("messageId") UUID messageId,
        @JsonProperty("decision") LlmDecision decision,
        @JsonProperty("severity") LlmSeverity severity,
        @JsonProperty("category") LlmCategory category,
        @JsonProperty("decision_id") @JsonAlias("decisionId") UUID decisionId,
        @JsonProperty("resolved_at") @JsonAlias("resolvedAt") Instant resolvedAt
) {
}
