package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.StudentBudgetRejected;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.Locale;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Errores nuevos explícitos; no reinterpreta excepciones de cuotas existentes. */
@RestControllerAdvice
public final class StudentBudgetExceptionHandler {
  /** Diagnóstico HTTP, separado de admisiones e intentos económicos. */
  private final MeterRegistry meters;

  /** @param registries registro opcional en slices web sin métricas */
  public StudentBudgetExceptionHandler(ObjectProvider<MeterRegistry> registries) {
    meters = registries.getIfAvailable();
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
    if (meters != null) {
      meters.counter("llm.gateway.economy.http.rejections", "reason", code).increment();
    }
    var result = ProblemDetail.forStatusAndDetail(status, "No se autorizó una nueva operación de IA");
    result.setType(URI.create("urn:tpi:llm:problem:" + code.replace('_', '-')));
    result.setInstance(URI.create(request.getRequestURI()));
    result.setTitle("Operación económica de IA no disponible");
    result.setProperty("error", code);
    ProblemDetailsFactory.addCorrelation(result, request);
    return switch (failure.code()) {
      case AI_BALANCE_EXHAUSTED ->
          ProblemDetailsFactory.decorate(result, LlmErrorCode.LLM_AI_BALANCE_EXHAUSTED.code());
      case OPERATION_UNAVAILABLE ->
          ProblemDetailsFactory.decorate(result, LlmErrorCode.LLM_OPERATION_UNAVAILABLE.code());
      case AI_PRICING_UNAVAILABLE ->
          ProblemDetailsFactory.decorate(result, LlmErrorCode.LLM_AI_PRICING_UNAVAILABLE.code());
      // ponytail: DEPENDENCY_UNAVAILABLE is the durable-boundary failure, reported as storage
      case DEPENDENCY_UNAVAILABLE -> ProblemDetailsFactory.decorate(result,
          LlmErrorCode.SERVICE_UNAVAILABLE.code(), java.util.Map.of("dependency", "storage"));
    };
  }
}
