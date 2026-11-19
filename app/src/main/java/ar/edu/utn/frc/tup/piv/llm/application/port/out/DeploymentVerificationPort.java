package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.Optional;
import java.util.UUID;

/**
 * Consulta metadata efectiva observada del deployment para una verificación.
 */
public interface DeploymentVerificationPort {

  /** Obtiene el snapshot vigente observado para un deployment.
   * @param deploymentId deployment consultado
   * @return metadata observada, vacía si no pudo obtenerse */
  Optional<ObservedDeployment> observe(UUID deploymentId);

  /**
   * Reads the deployment identity captured by the currently active
   * calibration.
   * @param courseCohortId calibration cohort
   * @param activationId active calibration run identifier
   * @return baseline deployment metadata, if an active calibration exists
   */
  Optional<ObservedDeployment> calibrationBaseline(UUID courseCohortId, UUID activationId);

  /**
   * Miembros del equipo certificados además de A (B y el árbitro), tal como
   * estaban al calibrar; A se verifica con {@link #calibrationBaseline}. Sin
   * equipo o con equipo incompleto, la lista viene vacía.
   * @param courseCohortId calibration cohort
   * @param activationId calibration run identifier
   * @return baseline de cada miembro certificado
   */
  default java.util.List<ObservedDeployment> certifiedTeamBaselines(UUID courseCohortId,
      UUID activationId) {
    return java.util.List.of();
  }

  /** Records one successful provider response for a deployment, including an
   * unknown fingerprint so absence remains observable.
   * @param deploymentId persisted deployment identity
   * @param providerFingerprint provider-reported fingerprint, if available */
  default void recordObservation(UUID deploymentId, String providerFingerprint) {
    // Implementations without observation storage remain compatible with this
    // hook.
  }

  /** Metadata segura observada; los campos ausentes no constituyen un veredicto.
   * @param deploymentId deployment observado
   * @param providerFingerprint fingerprint reportado
   * @param provider proveedor reportado
   * @param model modelo reportado
   * @param modelVersion versión reportada */
  record ObservedDeployment(
      UUID deploymentId,
      String providerFingerprint,
      String provider,
      String model,
      String modelVersion) {
  }
}
