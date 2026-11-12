package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentKeyException;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentKeyRateLimitException;
import ar.edu.utn.frc.tup.piv.llm.application.service.assistant.AssistantTokenCapException;
import ar.edu.utn.frc.tup.piv.llm.application.service.assistant.ClassifierUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.application.functiongate.FunctionGateException;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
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

  /** Convierte una falla codificada en su problema RFC 9457. El estado sale del
   * override de la falla o del catálogo; un código desconocido nunca expone su
   * mensaje y responde 500. En 403 y 400 conserva la extensión {@code error}.
   * @param exception falla codificada
   * @param request pedido HTTP, puede ser {@code null}
   * @return el problema con código, params y errors de la falla */
  public static ProblemDetail coded(CodedException exception, HttpServletRequest request) {
    LlmErrorCode known = LlmErrorCode.from(exception.code()).orElse(null);
    if (known == null) {
      return build(HttpStatus.INTERNAL_SERVER_ERROR, null, LlmErrorCode.INTERNAL_ERROR.code(), request);
    }
    HttpStatus status = LlmErrorCode.statusOf(exception);
    ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, exception.getMessage());
    addCorrelation(problem, request);
    decorate(problem, known.code(), exception.params(), exception.errors());
    if (exception instanceof StudentKeyException studentKey) {
      problem.setProperty("reason", studentKey.reason());
      if (studentKey.nextTurnSource() != null) {
        problem.setProperty("next_turn_source", studentKey.nextTurnSource());
      }
      if (studentKey.skippedKeys() != null) {
        problem.setProperty("skipped_keys", studentKey.skippedKeys());
      }
      if (studentKey.fallbackNextTurn() != null) {
        problem.setProperty("fallback_next_turn", studentKey.fallbackNextTurn());
      }
    }
    if (exception instanceof AssistantTokenCapException cap) {
      problem.setProperty("reason", "CHALLENGE_TOKEN_CAP_REACHED");
      problem.setProperty("used_tokens", cap.usedTokens());
      problem.setProperty("cap_tokens", cap.capTokens());
      problem.setProperty("assistance", cap.assistance());
    }
    if (exception instanceof ClassifierUnavailableException) {
      problem.setProperty("reason", "ASSISTANT_CLASSIFIER_UNAVAILABLE");
      problem.setProperty("assistance", "SOCRATIC_TUTOR");
    }
    if (exception instanceof FunctionGateException gate) {
      problem.setProperty("function", gate.function());
    }
    if (exception instanceof StudentKeyRateLimitException limit) {
      problem.setProperty("action", limit.action());
      problem.setProperty("retry_after", limit.retryAfter());
    }
    if (status == HttpStatus.FORBIDDEN) {
      problem.setProperty("error", "forbidden");
    } else if (status == HttpStatus.BAD_REQUEST) {
      problem.setProperty("error", "validation_error");
    }
    return problem;
  }

  /** Falla de validación de entrada con el detalle de cada campo.
   * @param detail texto para humanos
   * @param errors errores por campo, ver {@link #validationError}
   * @return una falla {@code VALIDATION_ERROR} con esos errores */
  public static CodedException invalidFields(String detail, List<Map<String, Object>> errors) {
    return LlmErrorCode.VALIDATION_ERROR.exception(detail, Map.of(), errors);
  }

  /** Falla de validación de entrada con el detalle de cada campo y su causa.
   * @param detail texto para humanos
   * @param errors errores por campo, ver {@link #validationError}
   * @param cause causa original
   * @return una falla {@code VALIDATION_ERROR} con esos errores */
  public static CodedException invalidFields(
      String detail, List<Map<String, Object>> errors, Throwable cause) {
    return new CodedException(
        LlmErrorCode.VALIDATION_ERROR.code(), detail, Map.of(), errors, cause);
  }

  /** Falla de validación por un único campo obligatorio ausente.
   * @param detail texto para humanos
   * @param field nombre del campo ausente
   * @return falla {@code VALIDATION_ERROR} con el campo requerido */
  public static CodedException requiredField(String detail, String field) {
    return invalidFields(detail, List.of(validationError(field, LlmErrorCode.VALIDATION_REQUIRED)));
  }

  /** Errores de validación de una paginación fuera de rango.
   * @param page página pedida, base cero
   * @param size tamaño pedido
   * @param maxSize tamaño máximo permitido
   * @return un error por cada parámetro fuera de rango, vacío si ambos son válidos */
  public static List<Map<String, Object>> pagingErrors(int page, int size, int maxSize) {
    List<Map<String, Object>> errors = new ArrayList<>();
    if (page < 0) {
      errors.add(validationError("page", LlmErrorCode.VALIDATION_OUT_OF_RANGE, Map.of("min", 0)));
    }
    if (size < 1 || size > maxSize) {
      errors.add(
          validationError(
              "size", LlmErrorCode.VALIDATION_OUT_OF_RANGE, Map.of("min", 1, "max", maxSize)));
    }
    return errors;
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
