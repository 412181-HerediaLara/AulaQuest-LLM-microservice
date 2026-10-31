package ar.edu.utn.frc.tup.piv.llm.configuration;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ProblemDetailsFactory;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.lang.NonNull;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Enforces the Gateway organization header on tenant routes. The query is
 * only compared with the header, and a service caller without the header is
 * rejected. Public routes, platform people without organization, and the
 * service-orgless diagnostics are exempt. */
@Component
public class OrganizationReceivingFilter extends OncePerRequestFilter {

  /** Base of the problem types of the platform. */
  private static final String ERROR_TYPE_BASE = "https://tpi.utn.frc/errors/";
  /** Problem type: the query names an organization other than the header. */
  static final String MISMATCH = "organization-mismatch";
  /** Problem type: a service call on a tenant route carries no organization. */
  static final String REQUIRED = "organization-required";
  /** Problem type: the query organization is not a UUID. */
  static final String MALFORMED = "organization-malformed";
  /** Gateway principal type for a service-to-service caller. */
  private static final String SERVICE_PRINCIPAL = "service";

  /** Serializer of the problem body. */
  private final ObjectMapper objectMapper;
  /** Private API prefix. */
  @Value("${app.api.private-path:/api/llm}")
  private String privateApiPath = "/api/llm";
  /** Public API prefix, outside organization selection. */
  @Value("${app.api.public-path:/api/llm/public}")
  private String publicApiPath = "/api/llm/public";

  /** @param objectMapperParam serializer of the problem body */
  public OrganizationReceivingFilter(ObjectMapper objectMapperParam) {
    this.objectMapper = objectMapperParam;
  }

  /** Applies the receiving rule or answers the typed problem.
   * @param request current request
   * @param response current response
   * @param chain remaining filters
   * @throws ServletException if a later filter fails
   * @throws IOException if the problem cannot be written */
  @Override
  protected void doFilterInternal(
      @NonNull HttpServletRequest request,
      @NonNull HttpServletResponse response,
      @NonNull FilterChain chain)
      throws ServletException, IOException {
    if (!isTenantRoute(request.getRequestURI())) {
      chain.doFilter(request, response);
      return;
    }
    boolean service = SERVICE_PRINCIPAL.equals(request.getHeader(IdentityHeaders.PRINCIPAL_TYPE));
    UUID header = uuidOrNull(request.getHeader(IdentityHeaders.ORGANIZATION_ID));
    String query = request.getParameter(OrganizationScopeContext.ORGANIZATION_PARAM);
    if (query != null && uuidOrNull(query) == null) {
      write(request, response, HttpStatus.BAD_REQUEST, MALFORMED,
          "El parámetro organization_id no es un UUID válido.");
      return;
    }
    if (service && header == null) {
      write(request, response, HttpStatus.FORBIDDEN, REQUIRED,
          "La llamada de servicio no informa la organización.");
      return;
    }
    if (header != null && query != null && !query.isBlank() && !header.equals(uuidOrNull(query))) {
      write(request, response, HttpStatus.FORBIDDEN, MISMATCH,
          "La organización del parámetro no coincide con la del token.");
      return;
    }
    chain.doFilter(request, response);
  }

  private boolean isTenantRoute(String path) {
    return (path.equals(privateApiPath) || path.startsWith(privateApiPath + "/"))
        && !(path.equals(publicApiPath) || path.startsWith(publicApiPath + "/"))
        && !path.equals(privateApiPath + "/internal")
        && !path.equals(privateApiPath + "/whoami");
  }

  private static UUID uuidOrNull(String value) {
    if (value == null || value.isBlank()) {
      return null;
    }
    try {
      return UUID.fromString(value.trim());
    } catch (IllegalArgumentException malformed) {
      return null;
    }
  }

  private void write(
      HttpServletRequest request, HttpServletResponse response, HttpStatus status,
      String type, String detail) throws IOException {
    LlmErrorCode code = status == HttpStatus.BAD_REQUEST
        ? LlmErrorCode.VALIDATION_ERROR : LlmErrorCode.FORBIDDEN;
    ProblemDetail problem = ProblemDetailsFactory.build(status, detail, code.code(), request);
    problem.setProperty("error", status == HttpStatus.BAD_REQUEST ? "validation_error" : "forbidden");
    problem.setType(URI.create(ERROR_TYPE_BASE + type));
    problem.setTitle(status == HttpStatus.BAD_REQUEST ? "Solicitud inválida" : "Acceso denegado");
    problem.setInstance(URI.create(request.getRequestURI()));
    response.setStatus(status.value());
    response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
    objectMapper.writeValue(response.getWriter(), problem);
  }
}
