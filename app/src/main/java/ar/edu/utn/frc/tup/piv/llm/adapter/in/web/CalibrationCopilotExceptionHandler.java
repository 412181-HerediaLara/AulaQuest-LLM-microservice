package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotException;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.cases.CopilotCaseException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiDisabledException;
import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Traduce las fallas del copiloto a RFC 7807 con su {@code code} del contrato,
 * {@code errors[]} y
 * {@code current_revision} cuando corresponde. El {@code detail} es un mensaje
 * fijo por código: nunca trae texto
 * interno, trazas ni prompts.
 */
@RestControllerAdvice(assignableTypes = CalibrationCopilotController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
public final class CalibrationCopilotExceptionHandler {

  /** Mensaje visible por código del contrato. */
  private static final Map<String, String> MESSAGES = Map.ofEntries(
      Map.entry("COPILOT_VALIDATION", "El pedido no es válido"),
      Map.entry("COPILOT_AI_DISABLED", "El curso no tiene IA habilitada para el copiloto"),
      Map.entry("COPILOT_SESSION_NOT_FOUND", "La sesión no existe"),
      Map.entry("COPILOT_TURN_NOT_FOUND", "El turno no existe"),
      Map.entry("COPILOT_REVISION_CONFLICT", "La sesión cambió; recargá para ver la versión vigente"),
      Map.entry("COPILOT_TURN_IN_PROGRESS", "Ya hay un turno en curso en la sesión"),
      Map.entry("COPILOT_STAGE_INCOMPLETE", "La etapa actual todavía no está completa"),
      Map.entry("COPILOT_HANDOFF_UNAVAILABLE", "La entrega de desafíos todavía no está disponible"),
      Map.entry("COPILOT_SESSION_EXPIRED", "La sesión venció; podés empezar una nueva"),
      Map.entry("COPILOT_TURN_LIMIT_REACHED", "La sesión alcanzó el límite de mensajes"),
      Map.entry("COPILOT_QUOTA_EXCEEDED", "No hay saldo disponible para el copiloto"));

  /** Mensajes del copiloto por código, copiados al crear el manejador. */
  private final Map<String, String> messages;

  /** Copia los mensajes fijos del copiloto. */
  public CalibrationCopilotExceptionHandler() {
    this.messages = Map.copyOf(MESSAGES);
  }

  /**
   * Falla de un caso de uso del copiloto (sesión, turno, etapa, revisión,
   * límite).
   *
   * @param exception falla con su código
   * @param request petición en curso
   * @return problema con el código, los motivos y la revisión vigente
   */
  @ExceptionHandler(CopilotException.class)
  ProblemDetail copilot(CopilotException exception, HttpServletRequest request) {
    List<Map<String, Object>> errors = new ArrayList<>();
    exception.errors().forEach(error -> errors.add(Map.of("path", error.path(), "code", error.code())));
    return problem(exception.code(), errors, exception.currentRevision(), request);
  }

  /**
   * Pedido de casos o ensayo rechazado antes de encolar (operaciones 8 y 9).
   *
   * @param exception falla con su código
   * @param request petición en curso
   * @return problema con el código y la revisión vigente, si la hay
   */
  @ExceptionHandler(CopilotCaseException.class)
  ProblemDetail cases(CopilotCaseException exception, HttpServletRequest request) {
    return problem(exception.code(), List.of(), exception.currentRevision(), request);
  }

  /**
   * El curso no tiene IA: el guard lo rechaza al encolar o al crear la sesión.
   *
   * @param exception rechazo del guard
   * @param request petición en curso
   * @return 403 {@code COPILOT_AI_DISABLED}
   */
  @ExceptionHandler(CourseAiDisabledException.class)
  ProblemDetail aiDisabled(CourseAiDisabledException exception, HttpServletRequest request) {
    return problem("COPILOT_AI_DISABLED", List.of(), null, request);
  }

  private ProblemDetail problem(String code, List<Map<String, Object>> errors, Long currentRevision,
      HttpServletRequest request) {
    LlmErrorCode known = LlmErrorCode.from(code).orElseThrow(() -> new IllegalStateException(
        "Código de copiloto sin catálogo: " + code));
    ProblemDetail problem = ProblemDetailsFactory.build(known.status(), messages.get(code), code, request);
    ProblemDetailsFactory.decorate(problem, code, Map.of(), errors);
    if (currentRevision != null) {
      problem.setProperty("current_revision", currentRevision);
    }
    return problem;
  }
}
