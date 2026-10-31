package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.AuthoringBlockedException;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Bloqueo del armado asistido de rúbrica: 429 RFC 7807 con
 * {@code Retry-After}, {@code retry_after} y {@code blocked_until}. */
@RestControllerAdvice(assignableTypes = {CourseRubricAssistController.class, CourseRubricAuthoringController.class})
@Order(Ordered.HIGHEST_PRECEDENCE)
public final class RubricAuthoringExceptionHandler {

  /** Código estable del bloqueo. */
  private final String code;

  /** Arma el problema con la fábrica común y el código del catálogo. */
  public RubricAuthoringExceptionHandler() {
    this.code = LlmErrorCode.EVALUATION_AUTHORING_BLOCKED.code();
  }

  /** @param blocked bloqueo vigente
   * @param request pedido en curso
   * @return 429 {@code EVALUATION_AUTHORING_BLOCKED} */
  @ExceptionHandler(AuthoringBlockedException.class)
  ResponseEntity<ProblemDetail> blocked(AuthoringBlockedException blocked, HttpServletRequest request) {
    ProblemDetail problem = ProblemDetailsFactory.build(HttpStatus.TOO_MANY_REQUESTS, blocked.getMessage(),
        code, request);
    ProblemDetailsFactory.decorate(problem, code,
        Map.of("retryAfterSeconds", blocked.retryAfterSeconds()));
    problem.setProperty("retry_after", blocked.retryAfterSeconds());
    problem.setProperty("blocked_until", blocked.blockedUntil().toString());
    return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
        .header(HttpHeaders.RETRY_AFTER, String.valueOf(blocked.retryAfterSeconds()))
        .body(problem);
  }
}
