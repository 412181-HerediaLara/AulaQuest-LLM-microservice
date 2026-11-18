package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto;

import ar.edu.utn.frc.tup.piv.llm.application.service.CourseChallengeCalibrationService;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Cómo se califica cada desafío del curso (panel).
 * @param challenges un ítem por desafío; el front resuelve el título */
public record CourseChallengeCalibrationsResponse(List<ChallengeItem> challenges) {

  /** @param items lectura del servicio
   * @return la respuesta */
  public static CourseChallengeCalibrationsResponse of(List<CourseChallengeCalibrationService.Item> items) {
    return new CourseChallengeCalibrationsResponse(items.stream().map(item -> {
      var c = item.calibration();
      return new ChallengeItem(c.challengeId(), new Calibration(c.governing().name(), c.calibrationRunId(),
          c.state(), c.frozenAt(), c.courseCalibrationNewer()), item.copilotSessionActive());
    }).toList());
  }

  /** @param challengeId desafío
   * @param calibration cómo se califica; sus campos van en el mismo nivel
   * @param copilotSessionActive hay sesión del copiloto activa */
  public record ChallengeItem(
      @JsonProperty("challenge_id") UUID challengeId,
      @JsonUnwrapped Calibration calibration,
      @JsonProperty("copilot_session_active") boolean copilotSessionActive) { }

  /** @param governing INHERITS, OWN o FROZEN
   * @param calibrationRunId corrida que lo rige (ausente sin calibración)
   * @param state estado de esa corrida (ausente si no hay)
   * @param frozenAt cuándo se congeló (ausente si no lo está)
   * @param courseCalibrationNewer la del curso es más nueva (false si hereda) */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public record Calibration(
      @JsonProperty("governing") String governing,
      @JsonProperty("calibration_run_id") UUID calibrationRunId,
      @JsonProperty("state") String state,
      @JsonProperty("frozen_at") Instant frozenAt,
      @JsonProperty("course_calibration_newer") boolean courseCalibrationNewer) { }
}
