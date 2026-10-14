package ar.edu.utn.frc.tup.piv.llm.domain.verification;

import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.UUID;

/** Resultado aditivo de una verificación periódica que F7 reporta (D-108); no
 * define estados de calibración y reasonCode es un código opaco de F7.
 * @param courseCohortId cohorte del curso afectada, obligatoria
 * @param deploymentId despliegue evaluador verificado, obligatorio
 * @param reasonCode causa reportada por F7, obligatoria y no vacía
 * @param incidentId incidente asociado, opcional */
public record VerificationResult(
    UUID courseCohortId,
    UUID deploymentId,
    String reasonCode,
    UUID incidentId) {

  /** Prefijo estable de la identidad de idempotencia del hecho. */
  private static final String IDENTITY_PREFIX = "llm.verification-result.v1/";

  /** Rechaza resultados incompletos antes de persistirlos. */
  public VerificationResult {
    Objects.requireNonNull(courseCohortId, "courseCohortId");
    Objects.requireNonNull(deploymentId, "deploymentId");
    Objects.requireNonNull(reasonCode, "reasonCode");
    if (reasonCode.isBlank()) {
      throw new IllegalArgumentException("VERIFICATION_REASON_CODE_BLANK");
    }
  }

  /** Clave determinista, estable ante reintentos del mismo resultado.
   * @return identificador de idempotencia del evento del outbox */
  public UUID verificationResultId() {
    String incident = incidentId == null ? "" : incidentId.toString();
    String identity = IDENTITY_PREFIX + courseCohortId + "/" + deploymentId + "/"
        + reasonCode + "/" + incident;
    return UUID.nameUUIDFromBytes(identity.getBytes(StandardCharsets.UTF_8));
  }
}
