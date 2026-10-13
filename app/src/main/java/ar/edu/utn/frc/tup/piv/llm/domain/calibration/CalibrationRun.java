package ar.edu.utn.frc.tup.piv.llm.domain.calibration;

import java.time.Instant;
import java.util.UUID;

public record CalibrationRun(
    UUID id,
    String state,
    int progress,
    UUID rubricVersionId,
    UUID goldenSetVersionId,
    UUID modelDeploymentId,
    Double maeFinal,
    Integer maxIndividualError,
    String reason,
    Instant createdAt,
    Instant finishedAt) {

  /**
   * Construye una corrida manual recién creada, sin resultados todavía.
   *
   * @param idParam identificador de la corrida
   * @param stateParam estado inicial de la corrida
   * @param progressParam progreso inicial de la corrida
   */
  public CalibrationRun(UUID idParam, String stateParam, int progressParam) {
    this(idParam, stateParam, progressParam, null, null, null, null, null, "MANUAL", Instant.now(), null);
  }
}
