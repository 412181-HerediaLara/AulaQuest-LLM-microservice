package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.calibration;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository.Run;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** DTO de frontera HTTP para {@link Run}: conserva el cable plano que el
 * adaptador exponía (identidad, progreso, objetivos, métricas y auditoría) pero
 * en snake_case, sin filtrar el tipo de {@code adapter.out.persistence}.
 * @param id identificador de la corrida
 * @param courseId curso propietario, o {@code null} si es institucional
 * @param stage etapa de la corrida ("COURSE" o "PLATFORM")
 * @param state estado de la corrida
 * @param progress porcentaje de avance
 * @param rubricVersionId versión de rúbrica calibrada
 * @param goldenSetVersionId versión de golden set calibrada
 * @param modelDeploymentId modelo candidato calibrado
 * @param maeFinal error absoluto medio final, o {@code null} si no terminó
 * @param maxIndividualError error individual máximo, o {@code null}
 * @param reason motivo de la corrida
 * @param createdAt fecha de creación
 * @param finishedAt fecha de finalización, o {@code null} si sigue en curso
 * @param failureCode código de falla, o {@code null}
 * @param failureDetail detalle de la falla, o {@code null}
 * @param expirationReason motivo de expiración, o {@code null} */
public record CalibrationRunResponse(
    UUID id,
    @JsonProperty("course_id") UUID courseId,
    String stage,
    String state,
    int progress,
    @JsonProperty("rubric_version_id") UUID rubricVersionId,
    @JsonProperty("golden_set_version_id") UUID goldenSetVersionId,
    @JsonProperty("model_deployment_id") UUID modelDeploymentId,
    @JsonProperty("mae_final") BigDecimal maeFinal,
    @JsonProperty("max_individual_error") Integer maxIndividualError,
    String reason,
    @JsonProperty("created_at") Instant createdAt,
    @JsonProperty("finished_at") Instant finishedAt,
    @JsonProperty("failure_code") String failureCode,
    @JsonProperty("failure_detail") String failureDetail,
    @JsonProperty("expiration_reason") String expirationReason) {

  /** @param run corrida del adaptador de persistencia
   * @return el DTO de frontera equivalente */
  public static CalibrationRunResponse from(Run run) {
    return new CalibrationRunResponse(
        run.id(),
        run.courseId(),
        run.stage(),
        run.state(),
        run.progress(),
        run.rubricVersionId(),
        run.goldenSetVersionId(),
        run.modelDeploymentId(),
        run.maeFinal(),
        run.maxIndividualError(),
        run.reason(),
        run.createdAt(),
        run.finishedAt(),
        run.failureCode(),
        run.failureDetail(),
        run.expirationReason());
  }

  /** @param runs corridas del adaptador de persistencia
   * @return los DTO de frontera equivalentes */
  public static List<CalibrationRunResponse> from(List<Run> runs) {
    return runs.stream().map(CalibrationRunResponse::from).toList();
  }
}
