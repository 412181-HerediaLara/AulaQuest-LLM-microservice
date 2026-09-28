package ar.edu.utn.frc.tup.piv.llm.domain.evaluation;

import java.time.Instant;
import java.util.UUID;

// Tarjeta del catálogo: cuenta dimensiones y casos sin exponer las fotos.
public record PresetSummary(
    UUID id,
    String title,
    String authorName,
    PresetVisibility visibility,
    int dimensionCount,
    int goldenSetCaseCount,
    Instant createdAt) { }
