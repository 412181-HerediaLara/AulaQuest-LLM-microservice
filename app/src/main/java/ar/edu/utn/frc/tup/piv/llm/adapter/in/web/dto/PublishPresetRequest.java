package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto;

import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.PresetVisibility;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;

// Cuerpo de POST /evaluation-presets. El Golden Set de origen es opcional y
// debe ser del mismo curso que la rúbrica.
public record PublishPresetRequest(
    @NotBlank @Size(max = PublishPresetRequest.MAX_TITLE_LENGTH) String title,
    @NotBlank String description,
    @NotBlank @Size(max = PublishPresetRequest.MAX_AUTHOR_LENGTH) String authorName,
    @NotNull PresetVisibility visibility,
    @NotNull UUID sourceRubricVersionId,
    UUID sourceGoldenSetVersionId) {
  /** Largo máximo del título, igual a la columna {@code title}. */
  static final int MAX_TITLE_LENGTH = 180;
  /** Largo máximo del nombre del autor (columna {@code author_name}). */
  static final int MAX_AUTHOR_LENGTH = 120;
}
