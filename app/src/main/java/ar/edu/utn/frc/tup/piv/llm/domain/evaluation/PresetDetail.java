package ar.edu.utn.frc.tup.piv.llm.domain.evaluation;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.UUID;

/** @param id preset id.
 * @param cursoCohorteId course cohorte id.
 * @param name preset name.
 * @param description preset description.
 * @param visibility preset visibility.
 * @param rubricVersionId rubric version id.
 * @param goldenSetVersionId golden set version id.
 * @param createdByUserId created by user id.
 * @param createdAt created at.
 * @param updatedAt updated at.
 * @param rubricSnapshot rubric snapshot.
 * @param goldenSetSnapshot golden set snapshot. */
@SuppressWarnings("PMD.CommentSize")
public record PresetDetail(
    UUID id,
    UUID cursoCohorteId,
    String name,
    String description,
    PresetVisibility visibility,
    UUID rubricVersionId,
    UUID goldenSetVersionId,
    UUID createdByUserId,
    Instant createdAt,
    Instant updatedAt,
    JsonNode rubricSnapshot,
    JsonNode goldenSetSnapshot
) {
}
