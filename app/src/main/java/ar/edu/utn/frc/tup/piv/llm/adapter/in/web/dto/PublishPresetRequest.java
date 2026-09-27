package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto;

import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.PresetVisibility;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;

/** @param name preset name.
 * @param description preset description.
 * @param visibility preset visibility.
 * @param rubricVersionId source rubric version id.
 * @param goldenSetVersionId source golden set version id. */
@SuppressWarnings("MagicNumber")
public record PublishPresetRequest(
    @NotBlank @Size(max = 180) String name,
    String description,
    @NotNull PresetVisibility visibility,
    @NotNull UUID rubricVersionId,
    UUID goldenSetVersionId
) {
}