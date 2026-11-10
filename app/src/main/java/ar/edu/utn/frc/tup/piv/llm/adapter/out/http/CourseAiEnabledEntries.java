package ar.edu.utn.frc.tup.piv.llm.adapter.out.http;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import org.slf4j.Logger;

/** Entradas y reglas de vencimiento de la caché de {@code ai_enabled} por cohorte. */
final class CourseAiEnabledEntries {
  /** Estado de Cursos que habilita un pedido de IA. */
  private static final String STATUS_PENDING = "PENDING";

  private CourseAiEnabledEntries() {
  }

  /** @param value estado cacheado
   * @param clock reloj del servicio
   * @return true si el valor de {@code ai_enabled} sigue vigente */
  static boolean isAiEnabledFresh(CachedValue value, Clock clock) {
    return value != null && clock.instant().isBefore(value.aiEnabledExpiresAt());
  }

  /** @param value estado cacheado
   * @param clock reloj del servicio
   * @return true si el permiso de calibración sigue vigente */
  static boolean isCalibrationFresh(CachedValue value, Clock clock) {
    return value != null && clock.instant().isBefore(value.calibrationExpiresAt());
  }

  /** @param value estado cacheado
   * @return permiso derivado del estado; una consulta fallida nunca habilita */
  static CalibrationPermission permissionFrom(CachedValue value) {
    if (value.notFound()) {
      return CalibrationPermission.NOT_FOUND;
    }
    if (value.failed()) {
      return CalibrationPermission.UNAVAILABLE;
    }
    if (Boolean.TRUE.equals(value.aiEnabled())) {
      return CalibrationPermission.ALLOWED;
    }
    if (STATUS_PENDING.equals(value.calibrationStatus()) && value.aiRequestedAt() != null) {
      return CalibrationPermission.ALLOWED;
    }
    return CalibrationPermission.DENIED;
  }

  /** WARN la primera vez que falla una cohorte y DEBUG mientras siga fallando.
   * @param log logger del cliente
   * @param stale entrada anterior de la cohorte, o {@code null}
   * @param reason causa resumida de la falla */
  static void logFailure(Logger log, CachedValue stale, String reason) {
    if (stale != null && stale.failed()) {
      log.debug("Courses sigue sin responder el estado de la cohorte: {}", reason);
    } else {
      log.warn("No se pudo consultar el estado de la cohorte a Courses: {}", reason);
    }
  }

  /** Conserva un rechazo y exige renovar una confirmación positiva.
   * @param lastKnown última entrada conocida, o {@code null}
   * @return rechazo confirmado o estado desconocido */
  static Boolean failedAiEnabled(CachedValue lastKnown) {
    return lastKnown != null && Boolean.FALSE.equals(lastKnown.aiEnabled()) ? Boolean.FALSE : null;
  }

  record CachedValue(
      Boolean aiEnabled,
      String calibrationStatus,
      OffsetDateTime aiRequestedAt,
      Instant aiEnabledExpiresAt,
      Instant calibrationExpiresAt,
      boolean failed,
      boolean notFound) { }
}
