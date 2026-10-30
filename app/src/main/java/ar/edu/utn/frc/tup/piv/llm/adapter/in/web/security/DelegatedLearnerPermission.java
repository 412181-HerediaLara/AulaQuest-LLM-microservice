package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import ar.edu.utn.frc.tup.p4.authz.AuthzIdentity;
import ar.edu.utn.frc.tup.p4.authz.AuthzProperties;
import ar.edu.utn.frc.tup.p4.authz.CallerContext;
import ar.edu.utn.frc.tup.p4.authz.PermissionEvaluator;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/** Permiso del alumno delegado en una ruta de servicio: el scope autoriza al
 * servicio, esto valida al alumno en la organización de la fila. Falla
 * cerrado con cualquier AUTHZ_MODE: sin organización o sin Users, 403; un
 * alumno de otra organización, 404. Sin alumno delegado tampoco pasa: el
 * llamador tiene que responder antes el 401. */
@Component
public class DelegatedLearnerPermission {
  /** Código para que el alumno lea la nota de su intento. */
  public static final String MY_EVALUATION_READ = "llm.my-evaluation.read";
  /** Código para que el alumno apele la nota de su intento. */
  public static final String EVALUATION_APPEAL = "llm.evaluation.appeal";

  /** Evaluador de permisos del starter. */
  private final PermissionEvaluator evaluator;
  /** Nombres de las cabeceras de identidad del starter. */
  private final AuthzProperties properties;

  /** @param evaluatorParam evaluador de permisos del starter
   * @param propertiesParam cabeceras de identidad del starter */
  public DelegatedLearnerPermission(
      PermissionEvaluator evaluatorParam, AuthzProperties propertiesParam) {
    this.evaluator = evaluatorParam;
    this.properties = propertiesParam;
  }

  /** Precondición: el llamador ya exigió servicio y alumno delegado (401).
   * @param caller servicio ya validado, con el alumno como delegado
   * @param organizationId organización de la fila; {@code null} deniega
   * @param permission código que tiene que tener el alumno
   * @throws ar.edu.utn.frc.tup.p4.authz.PermissionDeniedException 403
   * @throws ar.edu.utn.frc.tup.p4.authz.ResourceNotFoundException 404 */
  public void require(CallerIdentity caller, UUID organizationId, String permission) {
    CallerContext context = CallerContext.service(
        caller.serviceId(),
        scopes(),
        caller.delegatedUserId(),
        AuthzIdentity.current(properties.getHeaders()));
    evaluator.requireDelegatedActor(context, organizationId, permission, false);
  }

  private static Set<String> scopes() {
    Authentication auth = SecurityContextHolder.getContext().getAuthentication();
    if (auth == null) {
      return Set.of();
    }
    return auth.getAuthorities().stream()
        .map(GrantedAuthority::getAuthority)
        .collect(Collectors.toUnmodifiableSet());
  }
}
