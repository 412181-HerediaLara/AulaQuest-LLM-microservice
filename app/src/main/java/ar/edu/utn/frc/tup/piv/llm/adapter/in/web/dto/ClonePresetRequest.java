package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto;

import jakarta.validation.constraints.NotNull;
import java.util.UUID;

/** @param presetId preset id.
 * @param targetCourseCohorteId target course cohorte id. */
public record ClonePresetRequest(
    @NotNull UUID presetId,
    @NotNull UUID targetCourseCohorteId
) {
}
