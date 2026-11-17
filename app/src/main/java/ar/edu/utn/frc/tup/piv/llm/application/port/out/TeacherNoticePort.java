package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionMode;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

// Un evento por destinatario hacia notifications.events. Cada método escribe
// en el outbox, dentro de la transacción del hecho. El mismo hecho dos veces
// da un solo evento y ninguno lleva datos de alumnos. El nombre del curso no
// se manda (C18). No salen hasta que tpi-notifications tenga V137 (N1).
// Todos devuelven cuántos avisos nuevos entraron al outbox.
/** Avisos in-app a docentes y admins (ADR-032, adenda §6). */
public interface TeacherNoticePort {
  // Course notification facts with tenant, course, function, mode and schedule.
  record CourseModeChange(UUID organizationId, UUID courseId, ModelFunction function,
      FunctionMode mode, int policyVersion, Instant effectiveAt) { }

  /** Por qué se dio de baja sola una activación (§6.4). */
  enum AutoDeactivation {
    /** El docente dejó el curso. */
    LEFT_COURSE,
    /** Cambió su rol en el curso. */
    ROLE_CHANGED,
    /** Se quitó la key o el modelo de la activación. */
    MODEL_REMOVED
  }

  /** §6.1: key suspendida por fallas seguidas; avisa al dueño de cada
   * activación habilitada que la usa.
   * @param credentialId key personal suspendida
   * @param suspensionId token de la suspensión, identifica el hecho
   * @param until cuándo termina, o {@code null}
   * @return avisos nuevos escritos */
  int keySuspended(UUID credentialId, UUID suspensionId, Instant until);

  /** §6.2: key sin saldo (PROVIDER_ECONOMIC_QUOTA).
   * @param credentialId key personal sin saldo
   * @param suspensionId token de la suspensión, identifica el hecho
   * @return avisos nuevos escritos */
  int keyWithoutBalance(UUID credentialId, UUID suspensionId);

  // §6.3: otro docente reemplazó la activación; no dice quién.
  /** @param courseId curso
   * @param function función reemplazada
   * @param previousOwner dueño de la activación reemplazada
   * @param replacedAt cuándo se reemplazó, identifica el hecho
   * @return avisos nuevos escritos */
  int keyReplaced(UUID courseId, ModelFunction function, UUID previousOwner,
      Instant replacedAt);

  // §6.4: baja automática de una activación.
  /** @param courseId curso
   * @param function función de la activación
   * @param owner dueño de la activación
   * @param reason motivo de la baja
   * @param deactivatedAt cuándo se dio de baja, identifica el hecho
   * @return avisos nuevos escritos */
  int keyAutoDeactivated(UUID courseId, ModelFunction function, UUID owner,
      AutoDeactivation reason, Instant deactivatedAt);

  /** §6.5: se usó la key de la organización como respaldo; como máximo uno
   * por curso, función y día, al dueño de la activación.
   * @param key organización, curso y función del respaldo
   * @return avisos nuevos escritos */
  int fallbackUsed(FallbackSpendPort.Key key);

  /** §6.6: se alcanzó el tope de respaldo; uno por curso, función y período.
   * @param key organización, curso, función y período del tope
   * @param capUsd monto del tope
   * @return avisos nuevos escritos */
  int fallbackCapReached(FallbackSpendPort.Key key, BigDecimal capUsd);

  // §6.7: cambio programado, a los dueños de la función en la organización
  // (también desactivadas) y al ADMIN. El hecho es modo y fecha efectiva.
  /** @param organizationId organización de la política
   * @param function función cuyo modo cambia
   * @param newMode modo nuevo
   * @param effectiveAt fecha efectiva
   * @param requestedBy ADMIN que lo pidió, o {@code null}
   * @return avisos nuevos escritos */
  int modeChangeScheduled(UUID organizationId, ModelFunction function,
      FunctionMode newMode, Instant effectiveAt, UUID requestedBy);

  // §6.8: cambio aplicado; mismos destinatarios que el programado.
  /** @param organizationId organización de la política
   * @param function función cuyo modo cambió
   * @param newMode modo nuevo
   * @param requestedBy ADMIN que lo pidió, o {@code null}
   * @param policyVersion versión de la política resultante
   * @return avisos nuevos escritos */
  int modeChanged(UUID organizationId, ModelFunction function,
      FunctionMode newMode, UUID requestedBy, int policyVersion);

  /** §6.9: la función volvió a ORGANIZATION; va a los dueños de keys
   * habilitadas de esa función, que siguen con prioridad.
   * @param organizationId organización de la política
   * @param function función que volvió
   * @param policyVersion versión de la política resultante
   * @return avisos nuevos escritos */
  int returnedToOrganization(UUID organizationId, ModelFunction function,
      int policyVersion);

  /** Avisa a dueños del curso.
   * @param change datos de aviso
   * @return avisos creados */
  default int courseModeChanged(CourseModeChange change) {
    return 0;
  }

  // §6.10: correcciones que pasan a manual por vencer la retención; al dueño
  // de la activación o, si no hay, al de la última desactivada.
  /** @param organizationId organización, o {@code null} para deducirla
   * @param courseId curso
   * @param function función retenida
   * @param pendingCount cuántas pasan a manual
   * @param batchId identifica el lote vencido
   * @return avisos nuevos escritos */
  int gradingMovedToManual(UUID organizationId, UUID courseId,
      ModelFunction function, int pendingCount, String batchId);
}
