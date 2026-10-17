package ar.edu.utn.frc.tup.piv.llm.messaging.kafka;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.UUID;

/** Payload de {@code MATERIAL_INDEXED} en el cable {@code snake_case}
 * (contratos-kafka v8, #7444).
 * @param materialId identidad del material en Cursos
 * @param version versión indexada
 * @param courseCohortId cohorte propietaria
 * @param chunkCount fragmentos indexados */
public record MaterialIndexedPayload(
    @JsonProperty("material_id") String materialId,
    int version,
    @JsonProperty("course_cohort_id") UUID courseCohortId,
    @JsonProperty("chunk_count") int chunkCount) { }
