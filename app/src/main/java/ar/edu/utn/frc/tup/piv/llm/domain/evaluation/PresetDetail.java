package ar.edu.utn.frc.tup.piv.llm.domain.evaluation;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.UUID;

// Plantilla completa: fotos de la rúbrica y del Golden Set (este último puede
// ser null). Se guarda al publicar y se devuelve solo si es visible.
public record PresetDetail(
    UUID id,
    String title,
    String description,
    UUID authorUserId,
    String authorName,
    PresetVisibility visibility,
    UUID courseId,
    JsonNode rubricSnapshot,
    String suggestedUserPrompt,
    JsonNode goldenSetSnapshot,
    Instant createdAt) { }
