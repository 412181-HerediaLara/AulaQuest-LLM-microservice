package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/** Regla única de admisión de una mención al @agente, compartida por el
 * endpoint HTTP y el consumidor de eventos: rol del remitente, curso con IA y
 * agente habilitado en el curso, en ese orden. */
public final class MentionAdmissionPolicy {
  /** Roles que pueden mencionar al agente. */
  private static final Set<String> ROLES = Set.of("student", "teacher");

  /** Agente habilitado por curso; {@code null} en pruebas: atiende todos. */
  private final AgentEnablementService enablement;
  /** IA habilitada por curso; {@code null} en pruebas: no se consulta. */
  private final CourseAiGuard courseAiGuard;

  /** @param enablementParam habilitación por curso, o {@code null}
   * @param courseAiGuardParam guarda de IA del curso, o {@code null} */
  public MentionAdmissionPolicy(
      AgentEnablementService enablementParam, CourseAiGuard courseAiGuardParam) {
    this.enablement = enablementParam;
    this.courseAiGuard = courseAiGuardParam;
  }

  /** @param role rol declarado por el productor, tal como llegó
   * @param course curso-cohorte de la mención
   * @return la decisión de admisión */
  public Decision decide(String role, UUID course) {
    if (!isAllowedRole(role)) {
      return Decision.DROP_ROLE;
    }
    return courseDecision(course);
  }

  /** @param course curso-cohorte de la mención
   * @return si el curso puede recibir la respuesta del agente */
  public Decision courseDecision(UUID course) {
    if (courseAiGuard != null && !courseAiGuard.allows(course)) {
      return Decision.AI_DISABLED;
    }
    if (enablement != null && !enablement.isEnabled(course)) {
      return Decision.COURSE_DISABLED;
    }
    return Decision.ADMIT;
  }

  /** @param role rol declarado por el productor
   * @return si es un rol de persona que puede mencionar al agente */
  public static boolean isAllowedRole(String role) {
    return ROLES.contains(normalizedRole(role));
  }

  /** @return los roles que pueden mencionar al agente (inmutable) */
  public static Set<String> allowedRoles() {
    return ROLES;
  }

  /** @param role rol declarado, o {@code null}
   * @return el rol en minúsculas y sin espacios, o cadena vacía */
  public static String normalizedRole(String role) {
    return role == null ? "" : role.trim().toLowerCase(Locale.ROOT);
  }

  /** Resultado de evaluar una mención. */
  public enum Decision {
    /** Se puede resolver. */
    ADMIT,
    /** El rol no corresponde a una persona. */
    DROP_ROLE,
    /** El curso no tiene IA habilitada. */
    AI_DISABLED,
    /** El curso no tiene el agente habilitado. */
    COURSE_DISABLED
  }
}
