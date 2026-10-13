package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.configuration.IdentityHeaders;
import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Endpoints de sondeo e integración con el Gateway (Topic 01).
 * ${app.api.public-path}/ping -> sin token (prueba anti-spoofing)
 * ${app.api.private-path}/whoami -> cualquier usuario o servicio autenticado
 * ${app.api.private-path}/internal -> solo rol MS con scope M2M. */
@RestController
public class GatewayDiagnosticsController {

  /** Sondeo público sin autenticación, usado para probar que las cabeceras de
   * identidad spoofeadas por el cliente son descartadas antes de llegar al
   * Gateway.
   * @param req petición HTTP entrante.
   * @return diagnóstico con las cabeceras de identidad recibidas */
  @GetMapping("${app.api.public-path}/ping")
  public Map<String, Object> ping(HttpServletRequest req) {
    return buildResponse(req, null);
  }

  /** Sondeo autenticado accesible a cualquier usuario o servicio válido.
   * @param req petición HTTP entrante.
   * @param auth autenticación resuelta por Spring Security.
   * @return diagnóstico con las cabeceras de identidad recibidas */
  @GetMapping("${app.api.private-path}/whoami")
  public Map<String, Object> whoami(HttpServletRequest req, Authentication auth) {
    return buildResponse(req, auth);
  }

  /** Sondeo restringido a llamadas M2M con rol de microservicio y scope de
   * gestión de golden set.
   * @param req petición HTTP entrante.
   * @param auth autenticación resuelta por Spring Security.
   * @return diagnóstico con las cabeceras de identidad recibidas */
  @GetMapping("${app.api.private-path}/internal")
  @PreAuthorize("hasRole('MS') and hasAuthority('llm.golden-set.manage')")
  public Map<String, Object> internal(HttpServletRequest req, Authentication auth) {
    return buildResponse(req, auth);
  }

  /** Arma el diagnóstico común de los tres endpoints de sondeo.
   * @param req petición HTTP entrante.
   * @param auth autenticación resuelta, o {@code null} si no requiere auth
   * @return mapa con service, path, cabeceras de identidad recibidas */
  private Map<String, Object> buildResponse(HttpServletRequest req, Authentication auth) {
    Map<String, String> headers = new LinkedHashMap<>();
    List.of(
            IdentityHeaders.PRINCIPAL_TYPE, IdentityHeaders.USER_ID,
            IdentityHeaders.USER_ROLES, IdentityHeaders.SERVICE_ID,
            IdentityHeaders.SERVICE_SCOPES, IdentityHeaders.REQUEST_ID)
        .forEach(h -> headers.put(h, req.getHeader(h)));
    headers.put(
        "Authorization",
        req.getHeader("Authorization") == null ? null : "[presente, no se expone]");

    Map<String, Object> r = new LinkedHashMap<>();
    r.put("service", "llm-service");
    r.put("path", req.getRequestURI());
    r.put("received_headers", headers);
    r.put("principal", auth == null ? null : auth.getName());
    r.put(
        "authorities",
        auth == null
            ? List.of()
            : auth.getAuthorities().stream().map(GrantedAuthority::getAuthority).sorted().toList());
    return r;
  }
}
