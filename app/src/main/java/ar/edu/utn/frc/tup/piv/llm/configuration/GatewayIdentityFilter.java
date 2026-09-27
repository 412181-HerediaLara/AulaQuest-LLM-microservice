package ar.edu.utn.frc.tup.piv.llm.configuration;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.lang.NonNull;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** DEC-08 — Este servicio NO valida el JWT. Su Authentication sale
 * EXCLUSIVAMENTE de los headers X-* que inyecta el Gateway. Lo que los hace
 * confiables es que el puerto NO se publica (sin `ports:`). */
@Component
public class GatewayIdentityFilter extends OncePerRequestFilter {

  /** Longitud del prefijo {@code "Bearer "} (con el espacio final) en el header
   * Authorization. */
  private static final int BEARER_PREFIX_LENGTH = 7;
  /** Valor de {@code X-Principal-Type} para un alumno/docente autenticado. */
  private static final String TIPO_USER = "user";
  /** Valor de {@code X-Principal-Type} para un llamador M2M entre servicios. */
  private static final String TIPO_SERVICE = "service";
  /** Prefijo del header {@code Authorization} para un Bearer token. */
  private static final String BEARER_PREFIX = "Bearer ";
  /** Mínimo de segmentos `.` de un JWT (header.payload) para leer su payload. */
  private static final int JWT_MIN_PARTS = 2;

  /** Si está activo, autentica con {@link #workbenchUser} cuando no llegan
   * headers del Gateway. */
  @Value("${llm.workbench.enabled:false}")
  private boolean workbench;

  /** Identidad de usuario que se asume autenticada en modo workbench local. */
  @Value("${llm.workbench.user-id:11111111-1111-1111-1111-111111111111}")
  private String workbenchUser;

  /** El payload del Bearer se lee SIN verificar la firma (el JWT lo valida el
   * Gateway). Por eso queda apagado por defecto: solo debe activarse en
   * desarrollo/tests, nunca en despliegues donde el puerto del servicio sea
   * alcanzable sin pasar por el Gateway. */
  @Value("${app.security.trust-unsigned-bearer:false}")
  private boolean trustUnsignedBearer;

  /** Usado solo para decodificar el payload del bearer sin firma en {@link
   * #autenticarBearer}. */
  private final com.fasterxml.jackson.databind.ObjectMapper objectMapper;

  /** Crea el filtro con el decodificador de payload JWT predeterminado. */
  public GatewayIdentityFilter() {
    this.objectMapper = new com.fasterxml.jackson.databind.ObjectMapper();
  }

  /** Sobrescribe en tiempo de ejecución (p.ej. desde tests) la política de
   * confianza en bearers sin firma; no hay ganchos adicionales que una
   * subclase deba respetar.
   * @param trustUnsignedBearerParam nuevo valor de la política */
  public void setTrustUnsignedBearer(boolean trustUnsignedBearerParam) {
    this.trustUnsignedBearer = trustUnsignedBearerParam;
  }

  /** Autentica el request desde los headers del Gateway y sigue la cadena.
   * @param req request entrante
   * @param res response asociada
   * @param chain resto de la cadena de filtros a continuar
   * @throws ServletException si falla el resto de la cadena
   * @throws IOException si falla el resto de la cadena */
  @Override
  protected void doFilterInternal(
      @NonNull HttpServletRequest req, @NonNull HttpServletResponse res, @NonNull FilterChain chain)
      throws ServletException, IOException {
    String tipo = req.getHeader(IdentityHeaders.PRINCIPAL_TYPE);

    String authHeader = req.getHeader("Authorization");

    if (TIPO_USER.equals(tipo)) {
      autenticar(
          req.getHeader(IdentityHeaders.USER_ID),
          rolesDe(req.getHeader(IdentityHeaders.USER_ROLES)));
    } else if (TIPO_SERVICE.equals(tipo)) {
      autenticar(
          req.getHeader(IdentityHeaders.SERVICE_ID),
          scopesDe(req.getHeader(IdentityHeaders.SERVICE_SCOPES)));
    } else if (trustUnsignedBearer
        && authHeader != null
        && authHeader.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX_LENGTH)) {
      autenticarBearer(authHeader.substring(BEARER_PREFIX_LENGTH).trim());
    } else if (workbench) {
      // Soporte retrocompatible para modo workbench local
      autenticar(
          workbenchUser,
          List.of(
              new SimpleGrantedAuthority("ROLE_PROFESSOR"),
              new SimpleGrantedAuthority("ROLE_ADMIN"),
              new SimpleGrantedAuthority("ROLE_MS"),
              new SimpleGrantedAuthority("llm.golden-set.manage"),
              new SimpleGrantedAuthority("llm.rubric-template.manage"),
              new SimpleGrantedAuthority("llm.tutor.interact"),
              new SimpleGrantedAuthority("llm.rag.query")));
    }
    // Sin headers y sin workbench -> ruta pública. No autentica y no falla.

    chain.doFilter(req, res);
  }

  private void autenticarBearer(String token) {
    if (token == null || token.isBlank()) {
      return;
    }
    String[] parts = token.split("\\.");
    if (parts.length < JWT_MIN_PARTS) {
      return;
    }
    try {
      com.fasterxml.jackson.databind.JsonNode node =
          objectMapper.readTree(java.util.Base64.getUrlDecoder().decode(parts[1]));
      autenticar(principalDe(node), authoritiesDe(node));
    } catch (Exception ignored) {
      // Token no decodificable -> no autentica
    }
  }

  private String principalDe(com.fasterxml.jackson.databind.JsonNode node) {
    if (node.has("sub")) {
      return node.get("sub").asText();
    }
    return node.has("service_id") ? node.get("service_id").asText() : "m2m-service";
  }

  private List<GrantedAuthority> authoritiesDe(com.fasterxml.jackson.databind.JsonNode node) {
    List<GrantedAuthority> authorities = new java.util.ArrayList<>();
    if (node.has("scope")) {
      authorities.addAll(scopesDe(node.get("scope").asText().replace(" ", ",")));
    }
    if (node.has("scopes") && node.get("scopes").isArray()) {
      for (com.fasterxml.jackson.databind.JsonNode s : node.get("scopes")) {
        authorities.add(new SimpleGrantedAuthority(s.asText()));
      }
    }
    if (node.has("roles") && node.get("roles").isArray()) {
      for (com.fasterxml.jackson.databind.JsonNode r : node.get("roles")) {
        authorities.add(new SimpleGrantedAuthority("ROLE_" + r.asText()));
      }
    }
    return authorities;
  }

  private void autenticar(String principal, List<GrantedAuthority> authorities) {
    SecurityContextHolder.getContext()
        .setAuthentication(
            UsernamePasswordAuthenticationToken.authenticated(principal, null, authorities));
  }

  private List<GrantedAuthority> rolesDe(String header) {
    return partes(header).stream()
        .<GrantedAuthority>map(r -> new SimpleGrantedAuthority("ROLE_" + r))
        .toList();
  }

  /** DEC-05: MS es un ROL (-> ROLE_MS); los scopes son authorities peladas.
   * @param header valor crudo del header de scopes, separado por comas
   * @return authorities resueltas ("MS" traducido a ROLE_MS) */
  private List<GrantedAuthority> scopesDe(String header) {
    return partes(header).stream()
        .<GrantedAuthority>map(s -> new SimpleGrantedAuthority("MS".equals(s) ? "ROLE_MS" : s))
        .toList();
  }

  private List<String> partes(String header) {
    if (header == null || header.isBlank()) {
      return List.of();
    }
    return Arrays.stream(header.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
  }
}
