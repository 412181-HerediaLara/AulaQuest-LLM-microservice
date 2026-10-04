package ar.edu.utn.frc.tup.piv.llm.moderation.api.dto;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecisionEnum;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.UUID;

/** @param decision veredicto de POST /decisions (1.2.0): ALLOW, BLOCK, PENDING
 * @param severity severidad BAJA/MEDIA/ALTA, o {@code null} en PENDING
 * @param decisionId id de la decisión
 * @param classifierUsed proveedor que decidió, o {@code null} en PENDING
 * @param latencyMs latencia de la decisión, en milisegundos */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record ModerationDecisionResponse(
    @JsonProperty("decision") ModerationDecisionEnum decision,
    @JsonProperty("severity") String severity,
    @JsonProperty("decision_id") UUID decisionId,
    @JsonProperty("classifier_used") String classifierUsed,
    @JsonProperty("latency_ms") long latencyMs) { }
