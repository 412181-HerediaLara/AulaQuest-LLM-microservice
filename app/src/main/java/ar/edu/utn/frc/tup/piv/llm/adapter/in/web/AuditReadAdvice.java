package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GatewayIdentitySupport;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.HumanPrincipalSupport;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuditLoggingPort;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import java.util.List;
import java.util.UUID;
import org.springframework.core.MethodParameter;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;

/** Audita lecturas autorizadas antes de serializar datos de rúbricas, golden
 * sets, agente y auditoría. Un fallo de persistencia impide devolver el cuerpo. */
@RestControllerAdvice(assignableTypes = {RubricController.class, CourseGoldenSetController.class,
    CourseAgentController.class, AdminGoldenSetController.class,
    AdminCalibrationDraftController.class, CalibrationHistoryController.class})
public class AuditReadAdvice implements ResponseBodyAdvice<Object> {
  /** Identidad estable del catálogo global, sin recurso individual. */
  private static final UUID PLATFORM = new UUID(0L, 0L);
  /** Recursos individuales presentes en las rutas de lectura. */
  private static final List<String> RESOURCE_KEYS = List.of("versionId", "runId", "draftId");
  /** Registro persistente de auditoría. */
  private final AuditLoggingPort audit;
  /** Serializa exclusivamente metadatos de ruta. */
  private final ObjectMapper mapper;

  /** @param auditParam bitácora existente
   * @param mapperParam serializador */
  public AuditReadAdvice(AuditLoggingPort auditParam, ObjectMapper mapperParam) {
    this.audit = auditParam;
    this.mapper = mapperParam;
  }

  /** {@inheritDoc} */
  @Override
  public boolean supports(MethodParameter returnType,
      Class<? extends HttpMessageConverter<?>> converterType) {
    return returnType.hasMethodAnnotation(org.springframework.web.bind.annotation.GetMapping.class);
  }

  /** {@inheritDoc} */
  @Override
  public Object beforeBodyWrite(Object body, MethodParameter returnType, MediaType contentType,
      Class<? extends HttpMessageConverter<?>> converterType,
      ServerHttpRequest request, ServerHttpResponse response) {
    if (request.getMethod() != HttpMethod.GET || body == null || body instanceof ProblemDetail) {
      return body;
    }
    var servlet = ((ServletServerHttpRequest) request).getServletRequest();
    var authentication = SecurityContextHolder.getContext().getAuthentication();
    var details = GatewayIdentitySupport.detailsOf(authentication);
    UUID user = details.delegatedUser() == null || details.delegatedUser().isBlank()
        ? null : UUID.fromString(details.delegatedUser());
    CallerIdentity actor = HumanPrincipalSupport.isHumanCaller()
        ? CallerIdentity.ofUser(user, details.requestId(), details.traceparent())
        : new CallerIdentity(authentication.getName(), user, details.requestId(), details.traceparent());
    Map<?, ?> variables = variables(servlet);
    Object course = variables.get("courseId");
    UUID resource = resource(variables, course);
    var safe = mapper.createObjectNode();
    safe.put("route", String.valueOf(servlet.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE)));
    if (course != null) {
      safe.put("courseId", course.toString());
    }
    try {
      audit.record("audit.read", returnType.getContainingClass().getSimpleName(),
          resource, actor, safe.toString());
    } catch (DataAccessException exception) {
      throw CatalogCodes.unavailable("No se pudo registrar la lectura auditada", "audit", exception);
    }
    return body;
  }

  private static Map<?, ?> variables(HttpServletRequest request) {
    Object value = request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
    return value instanceof Map<?, ?> map ? map : Map.of();
  }

  private static UUID resource(Map<?, ?> variables, Object course) {
    for (String key : RESOURCE_KEYS) {
      Object id = variables.get(key);
      if (id != null) {
        return UUID.fromString(id.toString());
      }
    }
    return course == null ? PLATFORM : UUID.fromString(course.toString());
  }
}
