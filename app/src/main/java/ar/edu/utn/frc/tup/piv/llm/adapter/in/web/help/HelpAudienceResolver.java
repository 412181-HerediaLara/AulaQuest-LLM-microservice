package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.help;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.STUDENT_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;

import ar.edu.utn.frc.tup.p4.authz.AuthzIdentity;
import ar.edu.utn.frc.tup.p4.authz.AuthzProperties;
import ar.edu.utn.frc.tup.p4.authz.PermissionDeniedException;
import ar.edu.utn.frc.tup.p4.authz.PermissionEvaluator;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudienceForbiddenException;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/** Resolvedor de audiencia de ayuda por permisos. */
@Component
public class HelpAudienceResolver {

  /** Código de permiso para administradores. */
  public static final String PERMISSION_HELP_ADMIN = "llm.help-admin.read";

  /** Código de permiso para gestores. */
  public static final String PERMISSION_HELP_GESTOR = "llm.help-gestor.read";

  /** Código de permiso para profesores. */
  public static final String PERMISSION_HELP_PROFESSOR = "llm.help-professor.read";

  /** Código de permiso para estudiantes. */
  public static final String PERMISSION_HELP_STUDENT = "llm.help-student.read";

  /** Roles legacy para admin. */
  private static final String[] ADMIN_LEGACY = {ADMIN_ROLE};

  /** Roles legacy para gestor. */
  private static final String[] GESTOR_LEGACY = {GESTOR_ROLE};

  /** Roles legacy para profesor. */
  private static final String[] PROFESSOR_LEGACY = {
      PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE
  };

  /** Roles legacy para estudiante. */
  private static final String[] STUDENT_LEGACY = {STUDENT_ROLE};

  /** Evaluador de permisos del starter authz. */
  private final PermissionEvaluator evaluator;

  /** Configuración de cabeceras de identidad. */
  private final AuthzProperties properties;

  /** Constructor con inyección de dependencias.
   * @param evaluatorParam evaluador de permisos
   * @param propertiesParam configuración de cabeceras
   */
  @Autowired
  public HelpAudienceResolver(
      @Autowired(required = false) PermissionEvaluator evaluatorParam,
      @Autowired(required = false) AuthzProperties propertiesParam) {
    this.evaluator = evaluatorParam;
    this.properties = propertiesParam;
  }

  /** Resuelve la audiencia probando permisos en orden de privilegio.
   * @return audiencia efectiva resuelta
   * @throws HelpAudienceForbiddenException si no tiene permisos
   */
  public HelpAudience resolveAudience() {
    if (evaluator != null && properties != null) {
      AuthzIdentity identity = AuthzIdentity.current(properties.getHeaders());
      HelpAudience audience = probe(identity);
      if (audience != null) {
        return audience;
      }
    } else {
      HelpAudience audience = probeFromSecurityContext();
      if (audience != null) {
        return audience;
      }
    }
    throw new HelpAudienceForbiddenException("El usuario no posee permisos para el asistente de ayuda");
  }

  private HelpAudience probe(AuthzIdentity identity) {
    if (hasPermission(identity, PERMISSION_HELP_ADMIN, ADMIN_LEGACY)) {
      return HelpAudience.ADMIN;
    }
    if (hasPermission(identity, PERMISSION_HELP_GESTOR, GESTOR_LEGACY)) {
      return HelpAudience.GESTOR;
    }
    if (hasPermission(identity, PERMISSION_HELP_PROFESSOR, PROFESSOR_LEGACY)) {
      return HelpAudience.PROFESSOR;
    }
    if (hasPermission(identity, PERMISSION_HELP_STUDENT, STUDENT_LEGACY)) {
      return HelpAudience.STUDENT;
    }
    return null;
  }

  private HelpAudience probeFromSecurityContext() {
    Authentication auth = SecurityContextHolder.getContext().getAuthentication();
    if (auth == null) {
      return null;
    }
    Set<String> authorities = auth.getAuthorities().stream()
        .map(GrantedAuthority::getAuthority)
        .collect(Collectors.toSet());
    if (isAdmin(authorities)) {
      return HelpAudience.ADMIN;
    }
    if (isGestor(authorities)) {
      return HelpAudience.GESTOR;
    }
    if (isProfessor(authorities)) {
      return HelpAudience.PROFESSOR;
    }
    if (isStudent(authorities)) {
      return HelpAudience.STUDENT;
    }
    return null;
  }

  private static boolean isAdmin(Set<String> authorities) {
    return authorities.contains("ROLE_ADMIN") || authorities.contains(ADMIN_ROLE);
  }

  private static boolean isGestor(Set<String> authorities) {
    return authorities.contains("ROLE_GESTOR") || authorities.contains(GESTOR_ROLE);
  }

  private static boolean isProfessor(Set<String> authorities) {
    return authorities.contains("ROLE_PROFESSOR")
        || authorities.contains("ROLE_TEACHER")
        || authorities.contains(PROFESSOR_ROLE)
        || authorities.contains(TEACHER_ROLE);
  }

  private static boolean isStudent(Set<String> authorities) {
    return authorities.contains("ROLE_STUDENT") || authorities.contains(STUDENT_ROLE);
  }

  /** Verifica si la identidad posee el permiso dado.
   * @param identity identidad del llamador
   * @param permission código de permiso
   * @param legacyRoles roles legacy
   * @return true si posee el permiso
   */
  private boolean hasPermission(AuthzIdentity identity, String permission, String... legacyRoles) {
    try {
      evaluator.require(identity, permission, legacyRoles);
      return true;
    } catch (PermissionDeniedException e) {
      return false;
    }
  }
}
