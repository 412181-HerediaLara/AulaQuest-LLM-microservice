package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMutationDenialReason;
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
  private static final Logger LOG = LoggerFactory.getLogger(CourseMutationDiagnostic.class);

  private CourseMutationDiagnostic() { }

  /**
   * Construye la excepción 403 de denegación de mutación; el llamador la arroja.
   * @param courseId curso objetivo
   * @param actorUserId id del usuario delegado
   * @param membership membresía de Cursos
   * @return la excepción 403 ya construida
   */
  static CodedException reject(UUID courseId, UUID actorUserId, CourseMembershipPort.Membership membership) {
    String motivo = diagnosticar(membership);
    LOG.info(
        "Mutación denegada para el curso {}: actor={}, motivo={}, rol={}, status={}, canRead={}, canWrite={}",
        courseId,
        actorUserId,
        motivo,
        membership != null ? membership.role() : null,
        membership != null ? membership.status() : null,
        membership != null ? membership.canRead() : null,
        membership != null ? membership.canWrite() : null);

    return LlmErrorCode.FORBIDDEN.exception(
        "El actor no tiene permisos de escritura en este curso",
        courseParams(courseId, motivo));
  }

  /**
   * Diagnostica el motivo de rechazo de mutación; delega en
   * {@link CourseMembershipPort.Membership#mutationDenial()}, única fuente
   * de verdad de las reglas de mutación.
   * @param membership membresía de Cursos
   * @return código del motivo de rechazo
   */
  static String diagnosticar(CourseMembershipPort.Membership membership) {
    if (membership == null) {
      return CourseMutationDenialReason.SIN_ROL_EN_COHORTE.name();
    }
    return membership.mutationDenial();
  }

  static Map<String, Object> courseParams(UUID courseId, String motivo) {
    return courseId == null ? Map.of("reason", motivo) : Map.of("courseId", courseId.toString(), "reason", motivo);
  }
}
