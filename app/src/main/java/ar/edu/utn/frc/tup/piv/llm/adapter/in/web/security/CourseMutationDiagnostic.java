package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ActiveStatus;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Diagnóstico y emisión de rechazos defensivos en la autorización de
 * mutación de cursos.
 */
final class CourseMutationDiagnostic {

  /** Registro de diagnóstico defensivo para mutaciones de curso. */
  private static final Logger LOG = LoggerFactory.getLogger(CourseAuthorization.class);

  private CourseMutationDiagnostic() { }

  /**
   * Registra la denegación y arroja la excepción 403 con motivo defensivo.
   *
   * @param courseId curso objetivo
   * @param actorUserId id del usuario delegado
   * @param membership membresía informada por Cursos
   */
  static void reject(UUID courseId, UUID actorUserId, CourseMembershipPort.Membership membership) {
    String motivo = diagnosticar(membership);
    LOG.warn(
        "Mutación rechazada para el curso {}: actor={}, motivo={}, rol={}, status={}, canRead={}, canWrite={}",
        courseId,
        actorUserId,
        motivo,
        membership != null ? membership.role() : null,
        membership != null ? membership.status() : null,
        membership != null ? membership.canRead() : null,
        membership != null ? membership.canWrite() : null);

    throw LlmErrorCode.FORBIDDEN.exception(
        "El actor no tiene permisos de escritura en este curso",
        Map.of("courseId", courseId.toString(), "reason", motivo));
  }

  /**
   * Diagnostica el motivo específico por el cual una membresía no puede
   * mutar un curso.
   *
   * @param membership membresía informada por Cursos
   * @return código del motivo de rechazo
   */
  static String diagnosticar(CourseMembershipPort.Membership membership) {
    if (membership == null || membership.role() == null || membership.role().isBlank()) {
      return "SIN_ROL_EN_COHORTE";
    }
    if (!ActiveStatus.forTeacher(membership.status())) {
      return "ESTADO_COHORTE_NO_ACTIVA";
    }
    if (Boolean.FALSE.equals(membership.canRead())) {
      return "SIN_PERMISO_LECTURA";
    }
    if (!Boolean.TRUE.equals(membership.canWrite())) {
      return "SOLO_LECTURA_SIN_ESCRITURA";
    }
    return "ROL_NO_AUTORIZADO";
  }
}
