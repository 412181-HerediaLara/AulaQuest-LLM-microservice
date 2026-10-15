package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto;

import ar.edu.utn.frc.tup.piv.llm.application.port.in.ReprocessSkillIncidentUseCase.ReprocessingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.ReprocessingStatus;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.UUID;

/** Accepted skill incident reprocessing run.
 * @param reprocessingRunId subcorrida de reproceso registrada
 * @param status estado de la subcorrida tras la solicitud */
public record SkillIncidentReprocessResponse(
    @JsonProperty("reprocessing_run_id") UUID reprocessingRunId,
    @JsonProperty("status") ReprocessingStatus status) {

  /** @param result application result
   * @return HTTP representation */
  public static SkillIncidentReprocessResponse from(ReprocessingResult result) {
    return new SkillIncidentReprocessResponse(result.reprocessingRunId(), result.status());
  }
}
