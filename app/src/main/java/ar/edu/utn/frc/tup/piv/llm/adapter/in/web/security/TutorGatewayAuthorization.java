package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/** Validación de identidad gateway→servicio para el tutor (`POST
 * /api/llm/tutor/interactions`). Mismo patrón M2M que {@link
 * GoldenSetAuthorization}, con su propio scope de administración. Identidad
 * ya resuelta por {@code GatewayIdentityFilter}: ver {@link
 * GatewayIdentitySupport}. */
@Component
public class TutorGatewayAuthorization {
  /** Identidad de servicio confiable esperada en {@code X-Service-Id}. */
  private final String trustedService;

  /** Scope requerido para operar sobre el tutor. */
  private final String requiredScope;

  /** @param trustedServiceParam identidad de servicio confiable esperada.
   * @param requiredScopeParam scope requerido para operar sobre el tutor. */
  public TutorGatewayAuthorization(
      @Value("${llm.tutor.trusted-service}") String trustedServiceParam,
      @Value("${llm.tutor.required-scope}") String requiredScopeParam) {
    this.trustedService = trustedServiceParam;
    this.requiredScope = requiredScopeParam;
  }

  /** Valida servicio/scope y resuelve la identidad delegada.
   * @return la identidad delegada resuelta.
   * @throws ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException 401/403
   *     según falte el permiso o la identidad delegada sea inválida */
  public CallerIdentity require() {
    return GatewayIdentitySupport.requireServiceAndScope(trustedService, requiredScope);
  }

  /** Resuelve al alumno: el delegado si llega, si no {@code learnerId}.
   * @param learnerId alumno declarado en el cuerpo de la interacción.
   * @return la identidad del alumno que interactúa.
   * @throws ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException 401/403 */
  public CallerIdentity requireLearner(java.util.UUID learnerId) {
    return GatewayIdentitySupport.requireServiceAndScopeForLearner(
        trustedService, requiredScope, learnerId);
  }

  /** Flujo humano docente: principal {@code user} con rol docente o ADMIN. La
   * membresía en el curso la valida el llamador con {@code CourseAuthorization}.
   * @return actor humano resuelto. */
  public CallerIdentity requireHumanTeacher() {
    return HumanPrincipalSupport.requireUserWithRole(
        "GESTOR", "PROFESSOR", "PROFESSOR_READ_ONLY", "TEACHER", "DOCENTE", "ADMIN");
  }

  /** @return si el llamador actual tiene rol docente en el contexto de seguridad */
  public boolean isTeacher() {
    Authentication auth = SecurityContextHolder.getContext().getAuthentication();
    var details = GatewayIdentitySupport.detailsOf(auth);
    return auth != null
        && (auth.getAuthorities().stream()
                .anyMatch(a -> GatewayIdentitySupport.isTeacherRole(a.getAuthority()))
            || (details.userRoles() != null
                && details.userRoles().stream()
                    .anyMatch(GatewayIdentitySupport::isTeacherRole)));
  }

  /** @return conjunto de identificadores de curso asignados al docente llamador */
  public Set<String> teacherCourseIds() {
    Authentication auth = SecurityContextHolder.getContext().getAuthentication();
    var details = GatewayIdentitySupport.detailsOf(auth);
    return details != null && details.teacherCourseIds() != null
        ? details.teacherCourseIds()
        : Set.of();
  }
}
