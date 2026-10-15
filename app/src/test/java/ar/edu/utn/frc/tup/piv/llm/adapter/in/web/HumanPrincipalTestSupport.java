package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

/** Simula en unit tests el principal humano que deja {@code GatewayIdentityFilter}
 * ({@code X-Principal-Type: user}, sin {@code X-Service-*}). */
final class HumanPrincipalTestSupport {

  private HumanPrincipalTestSupport() { }

  /** Autentica como usuario humano con los roles indicados (sin prefijo). */
  static void asHumanUser(UUID userId, String... roles) {
    List<String> rolesList = Arrays.asList(roles);
    var authorities = rolesList.stream()
        .map(r -> new SimpleGrantedAuthority("ROLE_" + r))
        .collect(Collectors.toList());
    var token = UsernamePasswordAuthenticationToken.authenticated(
        userId.toString(), null, authorities);
    token.setDetails(new GatewayCallerDetails(
        userId.toString(), "req-1", "trace-1", Set.copyOf(rolesList)));
    SecurityContextHolder.getContext().setAuthentication(token);
  }

  /** Limpia el contexto de seguridad entre tests. */
  static void clear() {
    SecurityContextHolder.clearContext();
  }
}
