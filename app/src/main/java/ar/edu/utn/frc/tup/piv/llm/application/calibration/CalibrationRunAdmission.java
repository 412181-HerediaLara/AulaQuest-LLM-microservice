package ar.edu.utn.frc.tup.piv.llm.application.calibration;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CalibrationConflictException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import java.util.UUID;

/** Admits a draft calibration run only with certified provider limits.
 * Keeps the budget service unchanged: its transient {@code 503}
 * ({@code CALIBRATION_DEPENDENCY_FAILURE}) becomes an actionable {@code 409}
 * only on this path. */
final class CalibrationRunAdmission {
  /** Stable code for a deployment without a certified capability snapshot. */
  static final String PROVIDER_LIMITS_UNAVAILABLE = "PROVIDER_LIMITS_UNAVAILABLE";
  /** Stable code for a course without any eligible evaluator deployment. */
  static final String CALIBRATED_PROVIDER_UNAVAILABLE = "CALIBRATED_PROVIDER_UNAVAILABLE";
  /** Actionable detail for an uncertified model. */
  private static final String DETAIL_PROVIDER_LIMITS_UNAVAILABLE =
      "El modelo elegido no tiene límites certificados. Probá con otro modelo o pedí al"
          + " administrador que recertifique el proveedor.";
  /** Actionable detail for a course without an assigned evaluator. */
  private static final String DETAIL_CALIBRATED_PROVIDER_UNAVAILABLE =
      "El curso no tiene un modelo de evaluación asignado. Asigná un modelo antes de calibrar.";

  private CalibrationRunAdmission() { }

  /** Requires a certified capability snapshot for the selected deployment.
   * @param budget budget service that validates deployment metadata
   * @param draftId private draft identifier
   * @param deploymentId server selected deployment
   */
  static void requireCertifiedCapabilities(
      CalibrationBudgetService budget, UUID draftId, UUID deploymentId) {
    try {
      budget.requireProviderCapabilities(draftId, deploymentId);
    } catch (CodedException exception) {
      if (CatalogCodes.CALIBRATION_DEPENDENCY_FAILURE.equals(exception.code())
          && PROVIDER_LIMITS_UNAVAILABLE.equals(exception.getMessage())) {
        throw new CalibrationConflictException(
            PROVIDER_LIMITS_UNAVAILABLE, DETAIL_PROVIDER_LIMITS_UNAVAILABLE, exception);
      }
      throw exception;
    }
  }

  /** @return conflict raised when the course has no evaluator deployment */
  static CalibrationConflictException calibratedProviderUnavailable() {
    return new CalibrationConflictException(
        CALIBRATED_PROVIDER_UNAVAILABLE, DETAIL_CALIBRATED_PROVIDER_UNAVAILABLE);
  }
}
