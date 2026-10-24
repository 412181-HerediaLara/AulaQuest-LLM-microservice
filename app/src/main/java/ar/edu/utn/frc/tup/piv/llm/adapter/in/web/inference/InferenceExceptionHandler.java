package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.inference;

import ar.edu.utn.frc.tup.piv.llm.application.exception.IdempotencyKeyReusedException;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ProblemDetailsFactory;
import ar.edu.utn.frc.tup.piv.llm.application.inference.InferenceRejectedException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiDisabledException;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InvalidInferenceTransition;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.UnsupportedSchemaException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;

/** Errores RFC 7807 del endpoint de inferencia con la extensión {@code error}
 * estable del contrato y {@code request_id}. Nunca incluyen el pedido, la
 * salida ni secretos del proveedor. */
@RestControllerAdvice(assignableTypes = InferenceController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
public final class InferenceExceptionHandler {
  /** Segundos sugeridos antes de reintentar un rechazo temporal. */
  private static final int RETRY_AFTER_SECONDS = 30;

  /** Valor de {@code Retry-After} ante un rechazo temporal. */
  private final String retryAfter;

  /** Crea el manejador con la espera sugerida. */
  public InferenceExceptionHandler() {
    this.retryAfter = String.valueOf(RETRY_AFTER_SECONDS);
  }

  /** @param e pedido inválido o inexistente
   * @param request petición
   * @return el problema con su código */
  @ExceptionHandler(InferenceRequestException.class)
  ResponseEntity<ProblemDetail> invalid(InferenceRequestException e, HttpServletRequest request) {
    return problem(e.status(), e.code(), e.getMessage(), request);
  }

  /** @param e rechazo sin estado guardado
   * @param request petición
   * @return 409 evaluator_disabled o 503 con Retry-After */
  @ExceptionHandler(InferenceRejectedException.class)
  ResponseEntity<ProblemDetail> rejected(InferenceRejectedException e, HttpServletRequest request) {
    if (e.reason() == InferenceRejectedException.Reason.EVALUATOR_DISABLED) {
      return problem(HttpStatus.CONFLICT, e.reason().code(), "El evaluador está deshabilitado.", request);
    }
    var response = problem(HttpStatus.SERVICE_UNAVAILABLE, e.reason().code(),
        "No disponible por ahora; se puede reenviar el mismo inference_id.", request);
    response.getBody().setProperty("retry_after", RETRY_AFTER_SECONDS);
    return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
        .header(HttpHeaders.RETRY_AFTER, retryAfter).body(response.getBody());
  }

  /** @param e curso sin IA
   * @param request petición
   * @return 409 ai_disabled */
  @ExceptionHandler(CourseAiDisabledException.class)
  ResponseEntity<ProblemDetail> aiDisabled(CourseAiDisabledException e, HttpServletRequest request) {
    return problem(HttpStatus.CONFLICT, "ai_disabled", "El curso no tiene la IA habilitada.", request);
  }

  /** @param e misma clave con otro cuerpo
   * @param request petición
   * @return 422 idempotency_key_reused */
  @ExceptionHandler(IdempotencyKeyReusedException.class)
  ResponseEntity<ProblemDetail> reused(IdempotencyKeyReusedException e, HttpServletRequest request) {
    return problem(HttpStatus.UNPROCESSABLE_ENTITY, "idempotency_key_reused",
        "El inference_id ya se usó con otro cuerpo.", request);
  }

  /** @param e esquema fuera del subconjunto
   * @param request petición
   * @return 422 unsupported_response_schema */
  @ExceptionHandler(UnsupportedSchemaException.class)
  ResponseEntity<ProblemDetail> unsupported(UnsupportedSchemaException e, HttpServletRequest request) {
    return problem(HttpStatus.UNPROCESSABLE_ENTITY, "unsupported_response_schema", e.getMessage(), request);
  }

  /** @param e cancelación de algo ya despachado
   * @param request petición
   * @return 409 already_dispatched */
  @ExceptionHandler(InvalidInferenceTransition.class)
  ResponseEntity<ProblemDetail> dispatched(InvalidInferenceTransition e, HttpServletRequest request) {
    return problem(HttpStatus.CONFLICT, "already_dispatched", "La operación ya se despachó o terminó.", request);
  }

  /** @param e identidad o scope inválidos
   * @param request petición
   * @return 401 unauthorized o 403 forbidden */
  @ExceptionHandler(ResponseStatusException.class)
  ResponseEntity<ProblemDetail> identity(ResponseStatusException e, HttpServletRequest request) {
    HttpStatus status = HttpStatus.resolve(e.getStatusCode().value());
    if (status == HttpStatus.FORBIDDEN) {
      return problem(status, "forbidden", "No tenés permiso para esta operación.", request);
    }
    if (status == HttpStatus.UNAUTHORIZED) {
      return problem(status, "unauthorized", "Se requiere una identidad de servicio válida.", request);
    }
    return problem(status == null ? HttpStatus.INTERNAL_SERVER_ERROR : status,
        "service_unavailable", "No se pudo completar la operación de inferencia.", request);
  }

  /** @param e cuerpo ilegible, header obligatorio ausente, id mal formado o
   *     tipo de contenido
   * @param request petición
   * @return 400 validation_error */
  @ExceptionHandler({HttpMessageNotReadableException.class, MissingRequestHeaderException.class,
      MethodArgumentTypeMismatchException.class, HttpMediaTypeNotSupportedException.class})
  ResponseEntity<ProblemDetail> malformed(Exception e, HttpServletRequest request) {
    return problem(HttpStatus.BAD_REQUEST, "validation_error",
        "El cuerpo, los encabezados o los parámetros son inválidos.", request);
  }

  private static ResponseEntity<ProblemDetail> problem(HttpStatus status, String code, String detail,
      HttpServletRequest request) {
    LlmErrorCode common = switch (status) {
      case UNAUTHORIZED -> LlmErrorCode.UNAUTHENTICATED;
      case FORBIDDEN -> LlmErrorCode.FORBIDDEN;
      case NOT_FOUND -> LlmErrorCode.NOT_FOUND;
      case CONFLICT -> LlmErrorCode.CONFLICT;
      case BAD_REQUEST, UNPROCESSABLE_ENTITY -> LlmErrorCode.VALIDATION_ERROR;
      case SERVICE_UNAVAILABLE -> LlmErrorCode.SERVICE_UNAVAILABLE;
      default -> LlmErrorCode.INTERNAL_ERROR;
    };
    ProblemDetail problem = ProblemDetailsFactory.build(status, detail, common.code(), request);
    problem.setTitle(status.getReasonPhrase());
    problem.setProperty("error", code);
    return ResponseEntity.status(status).body(problem);
  }
}
