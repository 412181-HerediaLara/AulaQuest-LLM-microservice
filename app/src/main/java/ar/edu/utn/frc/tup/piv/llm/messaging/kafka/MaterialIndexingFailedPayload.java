package ar.edu.utn.frc.tup.piv.llm.messaging.kafka;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialIndexingFailureReason;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.UUID;

/** Payload de {@code MATERIAL_INDEXING_FAILED} en el cable {@code snake_case} del
 * contrato de plataforma (contratos-kafka v8, #7609).
 * @param materialId identidad del material en Cursos
 * @param version versión que falló
 * @param courseCohortId cohorte propietaria
 * @param failureReason uno de los ocho códigos del contrato, sin URL ni excepción */
public record MaterialIndexingFailedPayload(
    @JsonProperty("material_id") String materialId,
    int version,
    @JsonProperty("course_cohort_id") UUID courseCohortId,
    @JsonProperty("failure_reason") MaterialIndexingFailureReason failureReason) { }
