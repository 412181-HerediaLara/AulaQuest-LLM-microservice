package ar.edu.utn.frc.tup.piv.llm.compat.chat;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.UUID;

/**
 * Payload of the MODERATION_DECISION_EXPIRED Kafka event emitted by llm-service.
 *
 * @param messageId chat message identifier.
 * @param decisionId decision identifier from the PENDING record.
 * @param expiredAt expiration timestamp in UTC.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record LlmDecisionExpiredPayload(
        @JsonProperty("message_id") @JsonAlias("messageId") UUID messageId,
        @JsonProperty("decision_id") @JsonAlias("decisionId") UUID decisionId,
        @JsonProperty("expired_at") @JsonAlias("expiredAt") Instant expiredAt
) {
}
