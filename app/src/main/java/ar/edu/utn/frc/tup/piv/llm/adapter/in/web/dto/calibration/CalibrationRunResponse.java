package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.calibration;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

// Corrida de calibración expuesta en el contrato HTTP, en snake_case.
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
    @JsonProperty("expiration_reason") String expirationReason,
    @JsonInclude(JsonInclude.Include.NON_NULL) @JsonProperty("draft_id") UUID draftId,
    @JsonInclude(JsonInclude.Include.NON_NULL) @JsonProperty("parent_run_id") UUID parentRunId) {

  /** Corrida sin origen conocido: se omiten draft_id y parent_run_id.
   * @param id corrida
   * @param courseId curso
   * @param stage etapa
   * @param state estado
   * @param progress avance
   * @param rubricVersionId rúbrica
   * @param goldenSetVersionId golden set
   * @param modelDeploymentId modelo
   * @param maeFinal error medio
   * @param maxIndividualError error máximo
   * @param reason motivo
   * @param createdAt creación
   * @param finishedAt fin
   * @param failureCode código de falla
   * @param failureDetail detalle de falla
   * @param expirationReason motivo de expiración */
  public CalibrationRunResponse(UUID id, UUID courseId, String stage, String state, int progress,
      UUID rubricVersionId, UUID goldenSetVersionId, UUID modelDeploymentId, BigDecimal maeFinal,
      Integer maxIndividualError, String reason, Instant createdAt, Instant finishedAt,
      String failureCode, String failureDetail, String expirationReason) {
    this(id, courseId, stage, state, progress, rubricVersionId, goldenSetVersionId, modelDeploymentId,
        maeFinal, maxIndividualError, reason, createdAt, finishedAt, failureCode, failureDetail,
        expirationReason, null, null);
  }
}
