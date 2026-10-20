package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.StudentBudgetRejected;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.Locale;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Errores nuevos explícitos; no reinterpreta excepciones de cuotas existentes. */
@RestControllerAdvice
public final class StudentBudgetExceptionHandler {
  /** Crea el advice del framework, sin inicializar cuentas ni políticas. */
  public StudentBudgetExceptionHandler() {
    // El framework instancia este advice sin estado financiero propio.
  }

  /** @param failure rechazo seguro
   * @param request petición
   * @return problema financiero sin claves, prompts ni importes de terceros */
  @ExceptionHandler(StudentBudgetRejected.class)
  public ProblemDetail rejected(StudentBudgetRejected failure, HttpServletRequest request) {
    HttpStatus status = switch (failure.code()) {
      case AI_BALANCE_EXHAUSTED -> HttpStatus.TOO_MANY_REQUESTS;
      case OPERATION_UNAVAILABLE -> HttpStatus.CONFLICT;
      default -> HttpStatus.SERVICE_UNAVAILABLE;
    };
    String code = failure.code().name().toLowerCase(Locale.ROOT);
    var result = ProblemDetail.forStatusAndDetail(status, "No se autorizó una nueva operación de IA");
    result.setType(URI.create("urn:tpi:llm:problem:" + code.replace('_', '-')));
    result.setInstance(URI.create(request.getRequestURI()));
    result.setTitle("Operación económica de IA no disponible");
    result.setProperty("error", code);
    return result;
  }
}
