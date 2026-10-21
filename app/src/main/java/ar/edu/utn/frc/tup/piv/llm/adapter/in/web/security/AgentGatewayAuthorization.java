package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import java.util.UUID;
import java.util.Locale;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** Contrasta el {@code sender_role} de chat-service con la identidad del
 * Gateway (#4060): servicio confiable con scope, usuario real y su rol. Hasta
 * la adenda #4048 corre en modo observación (solo WARN); con
 * {@code llm.agent.enforce-gateway-identity=true} un servicio no confiable
 * recibe 401 y un rol que no coincide se descarta. */
@Component
public class AgentGatewayAuthorization {
  /** Logger de esta clase. */
  private static final Logger LOG = LoggerFactory.getLogger(AgentGatewayAuthorization.class);
  /** Roles de plataforma que corresponden a un alumno. */
  private static final Set<String> STUDENT_ROLES = Set.of("STUDENT", "ALUMNO", "ROLE_STUDENT");

  /** Veredicto sobre la identidad de la mención. */
  public enum Decision {
    /** La identidad es consistente (o se está en modo observación). */
    ALLOW,
    /** El rol declarado no coincide con el del usuario real: descarte. */
    DROP
  }

  /** Identidad de servicio confiable esperada en {@code X-Service-Id}. */
  private final String trustedService;
  /** Scope requerido para mencionar al agente. */
  private final String requiredScope;
  /** Si la validación corta (true) o solo observa (false). */
  private final boolean enforce;

  /** @param trustedServiceParam servicio confiable esperado
   * @param requiredScopeParam scope requerido para mencionar al agente
   * @param enforceParam si la validación corta o solo observa */
  public AgentGatewayAuthorization(
      @Value("${llm.agent.trusted-service:chat-service}") String trustedServiceParam,
      @Value("${llm.agent.required-scope:llm.agent.mention}") String requiredScopeParam,
      @Value("${llm.agent.enforce-gateway-identity:false}") boolean enforceParam) {
    this.trustedService = trustedServiceParam;
    this.requiredScope = requiredScopeParam;
    this.enforce = enforceParam;
  }

  /** @param senderRole rol que declara chat-service, ya autorizado por rol
   * @return {@link Decision#DROP} si el rol no coincide con el usuario real
   *     y la validación está activa; {@link Decision#ALLOW} si no
   * @throws ResponseStatusException 401 si la validación está activa y el
   *     llamador no es el servicio confiable con su scope */
  public Decision check(String senderRole) {
    Authentication auth = SecurityContextHolder.getContext().getAuthentication();
    if (GatewayIdentitySupport.isWorkbenchTrusted(auth)) {
      return Decision.ALLOW;
    }
    boolean trusted =
        auth != null
            && trustedService.equals(auth.getName())
            && GatewayIdentitySupport.hasAuthority(auth, requiredScope);
    GatewayCallerDetails details = GatewayIdentitySupport.detailsOf(auth);
    boolean consistent = hasDelegatedUser(details) && roleMatches(senderRole, details.userRoles());
    if (!enforce) {
      if (!trusted || !consistent) {
        LOG.warn(
            "Mención al agente con identidad no verificable (modo observación): servicio"
                + " confiable={}, rol consistente con el usuario real={}",
            trusted,
            consistent);
      }
      return Decision.ALLOW;
    }
    if (!trusted) {
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Falta el permiso requerido");
    }
    if (!consistent) {
      LOG.info("Mención al agente descartada: el rol declarado no coincide con el usuario real");
      return Decision.DROP;
    }
    return Decision.ALLOW;
  }

  /** @return el {@code X-Service-Id} autenticado por el Gateway, o
   *     {@code null} si no hay principal de servicio */
  public String callerServiceId() {
    Authentication auth = SecurityContextHolder.getContext().getAuthentication();
    if (auth == null || GatewayIdentitySupport.isWorkbenchTrusted(auth)) {
      return null;
    }
    return auth.getName();
  }

  /** El cobro nunca utiliza el bypass de workbench ni la identidad tolerante.
   * @param student alumno funcional
   * @return servicio confiable y alumno coincidente */
  public CallerIdentity requireBudgetActor(UUID student) {
    Authentication auth = SecurityContextHolder.getContext().getAuthentication();
    if (auth == null || GatewayIdentitySupport.isWorkbenchTrusted(auth)
        || !trustedService.equals(auth.getName()) || !GatewayIdentitySupport.hasAuthority(auth, requiredScope)) {
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Falta la identidad financiera de servicio");
    }
    return GatewayIdentitySupport.requireServiceAndScopeForLearner(trustedService, requiredScope, student);
  }

  /** @return el usuario real propagado en {@code X-Delegated-User}, o
   *     {@code null} si no llegó */
  public String delegatedUser() {
    GatewayCallerDetails details =
        GatewayIdentitySupport.detailsOf(SecurityContextHolder.getContext().getAuthentication());
    return hasDelegatedUser(details) ? details.delegatedUser().trim() : null;
  }

  private static boolean hasDelegatedUser(GatewayCallerDetails details) {
    return details.delegatedUser() != null && !details.delegatedUser().isBlank();
  }

  private static boolean roleMatches(String senderRole, Set<String> userRoles) {
    if (senderRole == null || userRoles == null) {
      return false;
    }
    return switch (senderRole.trim().toLowerCase(Locale.ROOT)) {
      case "student" ->
          userRoles.stream()
              .anyMatch(role -> STUDENT_ROLES.contains(role.trim().toUpperCase(Locale.ROOT)));
      case "teacher" -> userRoles.stream().anyMatch(GatewayIdentitySupport::isTeacherRole);
      default -> false;
    };
  }
}
