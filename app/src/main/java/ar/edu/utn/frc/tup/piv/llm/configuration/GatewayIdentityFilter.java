package ar.edu.utn.frc.tup.piv.llm.configuration;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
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
  /** Marca que distingue una autenticación resuelta por el bypass local de
   * workbench de una M2M real, para que el resto del código no necesite
   * volver a mirar headers para saberlo. */
  private static final String ROLE_WORKBENCH = "ROLE_WORKBENCH";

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

  /**
   * Enables the organization header requirement after rollout.
   */
  @Value("${multi-org.mode:off}")
  private String multiOrgMode = "off";

  /** Private path requiring a Gateway organization identity. */
  @Value("${app.api.private-path:/api/llm}")
  private String privateApiPath = "/api/llm";

  /** Public API path remains outside organization selection. */
  @Value("${app.api.public-path:/api/llm/public}")
  private String publicApiPath = "/api/llm/public";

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
    GatewayCallerDetails details = detallesDe(req);

    if (TIPO_USER.equals(tipo)) {
      autenticar(
          req.getHeader(IdentityHeaders.USER_ID),
          rolesDe(req.getHeader(IdentityHeaders.USER_ROLES)),
          conUsuarioAutenticado(details, req.getHeader(IdentityHeaders.USER_ID)));
    } else if (TIPO_SERVICE.equals(tipo)) {
      autenticar(
          req.getHeader(IdentityHeaders.SERVICE_ID),
          scopesDe(req.getHeader(IdentityHeaders.SERVICE_SCOPES)),
          details);
    } else if (trustUnsignedBearer
        && authHeader != null
        && authHeader.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX_LENGTH)) {
      autenticarBearer(authHeader.substring(BEARER_PREFIX_LENGTH).trim(), details);
    } else if (workbench) {
      // Soporte retrocompatible para modo workbench local. ROLE_WORKBENCH
      // marca que esta identidad viene del bypass, no de un M2M real: el
      // resto del código lo usa para no exigir coincidencia de servicio.
      autenticar(
          workbenchUser,
          List.of(
              new SimpleGrantedAuthority("ROLE_PROFESSOR"),
              new SimpleGrantedAuthority("ROLE_ADMIN"),
              new SimpleGrantedAuthority("ROLE_MS"),
              new SimpleGrantedAuthority(ROLE_WORKBENCH),
              new SimpleGrantedAuthority("llm.golden-set.manage"),
              new SimpleGrantedAuthority("llm.rubric-template.manage"),
              new SimpleGrantedAuthority("llm.tutor.interact"),
              new SimpleGrantedAuthority("llm.rag.query")),
          new GatewayCallerDetails(
              workbenchUser,
              details.requestId(),
              details.traceparent(),
              details.teacherCourseIds(),
              details.userRoles()));
    }
    // Sin headers y sin workbench -> ruta pública. No autentica y no falla.

    if (requiresOrganization(req, tipo)
        && !isUuid(req.getHeader(IdentityHeaders.ORGANIZATION_ID))) {
      organizationContextNotFound(req, res);
      return;
    }

    chain.doFilter(req, res);
  }

  private boolean requiresOrganization(HttpServletRequest request, String principalType) {
    String path = request.getRequestURI();
    return "on".equalsIgnoreCase(multiOrgMode)
        && TIPO_USER.equals(principalType)
        && (path.equals(privateApiPath) || path.startsWith(privateApiPath + "/"))
        && !(path.equals(publicApiPath) || path.startsWith(publicApiPath + "/"));
  }

  private boolean isUuid(String value) {
    return value != null
        && value.matches("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}");
  }

  private void organizationContextNotFound(HttpServletRequest request, HttpServletResponse response)
      throws IOException {
    Map<String, Object> problem = new LinkedHashMap<>();
    problem.put("type", URI.create("about:blank"));
    problem.put("title", "Recurso no disponible");
    problem.put("status", HttpStatus.NOT_FOUND.value());
    problem.put("detail", "El recurso solicitado no está disponible");
    problem.put("error", "not_found");
    problem.put("request_id", request.getHeader(IdentityHeaders.REQUEST_ID));
    String traceparent = request.getHeader(IdentityHeaders.TRACEPARENT);
    if (traceparent != null) {
      problem.put(IdentityHeaders.TRACEPARENT, traceparent);
    }
    response.setStatus(HttpStatus.NOT_FOUND.value());
    response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
    objectMapper.writeValue(response.getOutputStream(), problem);
  }

  /** Sets the multi-organization mode in focused filter tests.
   * @param mode configured multi-organization mode */
  public void setMultiOrgMode(String mode) {
    this.multiOrgMode = mode;
  }

  /** Lee, una única vez y siempre case-insensitive vía {@link
   * HttpServletRequest#getHeader}, los datos de identidad que no forman parte
   * del principal/authorities de Spring Security pero que el resto del
   * código necesita (usuario delegado, correlación, cursos del docente).
   * @param req request entrante
   * @return los detalles resueltos, vacíos si no vinieron headers */
  private GatewayCallerDetails detallesDe(HttpServletRequest req) {
    return new GatewayCallerDetails(
        req.getHeader(IdentityHeaders.DELEGATED_USER),
        req.getHeader(IdentityHeaders.REQUEST_ID),
        req.getHeader(IdentityHeaders.TRACEPARENT),
        cursosDe(req.getHeader(IdentityHeaders.TEACHER_COURSE_IDS)),
        rolesCrudosDe(req.getHeader(IdentityHeaders.USER_ROLES)));
  }

  /** Registra el usuario de {@code X-User-Id} en los detalles. Un
   * {@code X-Delegated-User} con este principal se descarta.
   * @param details detalles leídos de los headers
   * @param userId valor de {@code X-User-Id}, puede ser {@code null}
   * @return copia con el usuario autenticado, o los mismos detalles */
  private GatewayCallerDetails conUsuarioAutenticado(
      GatewayCallerDetails details, String userId) {
    if (userId == null || userId.isBlank()) {
      return details;
    }
    return new GatewayCallerDetails(
        userId,
        details.requestId(),
        details.traceparent(),
        details.teacherCourseIds(),
        details.userRoles());
  }

  /** A diferencia de {@link #rolesDe}, conserva los roles sin prefijo
   * {@code ROLE_}: lo necesitan chequeos M2M sin importar el tipo de
   * principal de la request.
   * @param header valor crudo de {@code X-User-Roles}, o {@code null}
   * @return roles sin prefijo, vacío si no vino el header */
  private Set<String> rolesCrudosDe(String header) {
    return Set.copyOf(partes(header));
  }

  private void autenticarBearer(String token, GatewayCallerDetails details) {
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
      autenticar(principalDe(node), authoritiesDe(node), details);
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

  private void autenticar(
      String principal, List<GrantedAuthority> authorities, GatewayCallerDetails details) {
    var token = UsernamePasswordAuthenticationToken.authenticated(principal, null, authorities);
    token.setDetails(details);
    SecurityContextHolder.getContext().setAuthentication(token);
  }

  private List<GrantedAuthority> rolesDe(String header) {
    return partes(header).stream()
        .<GrantedAuthority>map(r -> new SimpleGrantedAuthority("ROLE_" + r))
        .toList();
  }

  /** DEC-05: MS es un ROL (-> ROLE_MS); los scopes son authorities peladas.
   * @param header valor crudo del header de scopes (separado por coma o
   *     espacio, como un scope de OAuth2)
   * @return authorities resueltas ("MS" traducido a ROLE_MS) */
  private List<GrantedAuthority> scopesDe(String header) {
    return partes(header).stream()
        .<GrantedAuthority>map(s -> new SimpleGrantedAuthority("MS".equals(s) ? "ROLE_MS" : s))
        .toList();
  }

  /** Separador de coma y/o espacio: cubre tanto roles (coma) como scopes
   * (espacio, estilo OAuth2), los dos formatos que ya usaba el Gateway.
   * @param header valor crudo del header, o {@code null}
   * @return partes no vacías, vacío si no vino el header */
  private List<String> partes(String header) {
    if (header == null || header.isBlank()) {
      return List.of();
    }
    return Arrays.stream(header.split("[,\\s]+"))
        .map(String::trim)
        .filter(s -> !s.isEmpty())
        .toList();
  }

  /** Cursos asignados al docente ({@code X-Teacher-Course-Ids}), separados por
   * coma o espacio (mismo formato que ya validaba {@code
   * ModerationCourseAuthorization} antes de esta corrección).
   * @param header valor crudo del header, o {@code null}
   * @return cursos parseados, vacío si no vino el header */
  private Set<String> cursosDe(String header) {
    if (header == null || header.isBlank()) {
      return Set.of();
    }
    return Arrays.stream(header.split("[,\\s]+"))
        .map(String::trim)
        .filter(s -> !s.isEmpty())
        .collect(java.util.stream.Collectors.toUnmodifiableSet());
  }
}
