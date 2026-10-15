package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;

/**
 * Helper único que arma la forma común de error RFC 9457 del servicio.
 * Agrega a cada ProblemDetail las extensiones code, params, errors y
 * timestamp, y opcionalmente request_id y traceparent. No toca type,
 * title, detail ni las extensiones históricas (error y extras).
 */
public final class ProblemDetailsFactory {

  /** Extensión con el identificador estable del error. */
  public static final String CODE = "code";
  /** Extensión con los datos variables del mensaje. */
  public static final String PARAMS = "params";
  /** Extensión con la lista de errores de validación por campo. */
  public static final String ERRORS = "errors";
  /** Extensión con la marca temporal del error. */
  public static final String TIMESTAMP = "timestamp";
  /** Extensión con el identificador de correlación del pedido. */
  public static final String REQUEST_ID = "request_id";
  /** Header con el identificador de correlación del pedido. */
  public static final String REQUEST_ID_HEADER = "X-Request-Id";
  /** Header W3C Trace Context. */
  public static final String TRACEPARENT_HEADER = "traceparent";

  private ProblemDetailsFactory() {
  }

  /** Decora un problema existente con la forma común de error.
   * @param problem problema ya construido
   * @param code identificador estable del error
   * @return el mismo problema decorado */
  public static ProblemDetail decorate(ProblemDetail problem, String code) {
    return decorate(problem, code, Map.of(), List.of());
  }

  /** Decora un problema existente con código y parámetros.
   * @param problem problema ya construido
   * @param code identificador estable del error
   * @param params datos variables del mensaje
   * @return el mismo problema decorado */
  public static ProblemDetail decorate(
      ProblemDetail problem, String code, Map<String, Object> params) {
    return decorate(problem, code, params, List.of());
  }

  /** Decora un problema con código, parámetros y errores de validación.
   * @param problem problema ya construido
   * @param code identificador estable del error
   * @param params datos variables del mensaje
   * @param errors errores de validación por campo
   * @return el mismo problema decorado */
  public static ProblemDetail decorate(
      ProblemDetail problem, String code, Map<String, Object> params,
      List<Map<String, Object>> errors) {
    problem.setProperty(CODE, code);
    problem.setProperty(PARAMS, params == null ? Map.of() : Map.copyOf(params));
    problem.setProperty(ERRORS, errors == null ? List.of() : List.copyOf(errors));
    problem.setProperty(TIMESTAMP, Instant.now().truncatedTo(ChronoUnit.SECONDS).toString());
    return problem;
  }

  /** Construye un problema con la forma común y el contexto de correlación.
   * @param status estado HTTP
   * @param detail texto para humanos
   * @param code identificador estable del error
   * @param request pedido HTTP, puede ser {@code null}
   * @return el problema decorado */
  public static ProblemDetail build(
      HttpStatus status, String detail, String code, HttpServletRequest request) {
    ProblemDetail problem = detail == null
        ? ProblemDetail.forStatus(status)
        : ProblemDetail.forStatusAndDetail(status, detail);
    addCorrelation(problem, request);
    return decorate(problem, code, Map.of(), List.of());
  }

  /** Arma una entrada de error de validación por campo.
   * @param field nombre del campo inválido
   * @param code código de validación
   * @param params datos variables de la regla
   * @return el mapa {@code {field, code, params}} */
  public static Map<String, Object> validationError(
      String field, LlmErrorCode code, Map<String, Object> params) {
    Map<String, Object> error = new LinkedHashMap<>();
    error.put("field", field);
    error.put("code", code.code());
    error.put("params", params == null ? Map.of() : Map.copyOf(params));
    return error;
  }

  /** Arma una entrada de error de validación sin parámetros.
   * @param field nombre del campo inválido
   * @param code código de validación
   * @return el mapa {@code {field, code, params}} */
  public static Map<String, Object> validationError(String field, LlmErrorCode code) {
    return validationError(field, code, Map.of());
  }

  /** Copia {@code request_id} y {@code traceparent} del pedido al problema.
   * @param problem problema a completar
   * @param request pedido en curso, puede ser {@code null} */
  public static void addCorrelation(ProblemDetail problem, HttpServletRequest request) {
    if (request == null) {
      return;
    }
    String requestId = request.getHeader(REQUEST_ID_HEADER);
    if (requestId == null) {
      Object attr = request.getAttribute(REQUEST_ID_HEADER);
      if (attr != null) {
        requestId = attr.toString();
      }
    }
    problem.setProperty(REQUEST_ID, requestId);
    String traceparent = request.getHeader(TRACEPARENT_HEADER);
    if (traceparent != null) {
      problem.setProperty(TRACEPARENT_HEADER, traceparent);
    }
  }
}
