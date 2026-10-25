package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption.ConsumptionFormat;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.CreditPresentationPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.AmountBelowMinimumException;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.BudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.IdempotencyConflictException;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.InvalidConsumptionAmountException;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.InvalidConsumptionParameterException;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.UnknownConsumptionDomainException;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.UnknownConsumptionProviderException;
import jakarta.servlet.http.HttpServletRequest;
import java.math.RoundingMode;
import java.net.URI;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

/** Errores RFC 9457 de las consultas de consumo de IA.
 * Cada problema conserva su {@code type} {@code urn:tpi:llm:problem:<slug>} y la
 * extensión {@code error}, y suma la forma común ({@code code}, {@code params},
 * {@code errors}, {@code timestamp}). */
@RestControllerAdvice(
    assignableTypes = {AiConsumptionController.class, CourseBudgetController.class,
        AiCredentialFundsController.class, IndividualBudgetController.class, CourseConsumptionController.class,
        StudentCreditController.class, AdminCreditController.class, CourseCreditController.class})
@Order(Ordered.HIGHEST_PRECEDENCE)
public final class AiConsumptionExceptionHandler {
  /** Prefijo de los tipos de problema del servicio. */
  private static final String TYPE_PREFIX = "urn:tpi:llm:problem:";
  /** Nombre de la extension con el codigo corto de error. */
  private static final String PROP_ERROR = "error";
  /** Segundos que se sugiere esperar ante una dependencia caida. */
  private static final int RETRY_AFTER_SECONDS = 30;

  /** Logger de infraestructura; nunca recibe datos del pedido. */
  private final Logger logger;

  /** Crea el manejador con su logger. */
  public AiConsumptionExceptionHandler() {
    this.logger = LoggerFactory.getLogger(AiConsumptionExceptionHandler.class);
  }

  /** @param failure rechazo canónico, sin datos sensibles
   * @param request petición
   * @return error financiero explícito */
  @ExceptionHandler(EconomicFailure.class)
  ProblemDetail economicFailure(EconomicFailure failure, HttpServletRequest request) {
    HttpStatus status = switch (failure.reason()) {
      case INSUFFICIENT_BALANCE -> HttpStatus.TOO_MANY_REQUESTS;
      case IDEMPOTENCY_CONFLICT, STALE_CLAIM, OPERATION_CLOSED, ATTEMPT_IN_FLIGHT -> HttpStatus.CONFLICT;
      default -> HttpStatus.SERVICE_UNAVAILABLE;
    };
    String code = switch (failure.reason()) {
      case INSUFFICIENT_BALANCE -> "ai_balance_exhausted";
      case IDEMPOTENCY_CONFLICT -> "idempotency_conflict";
      case STALE_CLAIM, OPERATION_CLOSED, ATTEMPT_IN_FLIGHT -> "operation_unavailable";
      default -> "dependency_unavailable";
    };
    LlmErrorCode errorCode = switch (failure.reason()) {
      case INSUFFICIENT_BALANCE -> LlmErrorCode.LLM_AI_BALANCE_EXHAUSTED;
      case IDEMPOTENCY_CONFLICT -> LlmErrorCode.LLM_IDEMPOTENCY_KEY_REUSED;
      case STALE_CLAIM, OPERATION_CLOSED, ATTEMPT_IN_FLIGHT -> LlmErrorCode.LLM_OPERATION_UNAVAILABLE;
      default -> LlmErrorCode.SERVICE_UNAVAILABLE;
    };
    Map<String, Object> params = errorCode == LlmErrorCode.SERVICE_UNAVAILABLE
        ? Map.of("dependency", "storage") : Map.of();
    var result = problem(status, code.replace('_', '-'), "Operación económica no disponible",
        "No fue posible completar la operación económica de forma segura", request, errorCode, params);
    result.setProperty(PROP_ERROR, code);
    return result;
  }

  /** @param exception parametro invalido
   * @param request peticion en curso
   * @return 422 con el nombre del parametro */
  @ExceptionHandler(InvalidConsumptionParameterException.class)
  ProblemDetail invalidParameter(
      InvalidConsumptionParameterException exception, HttpServletRequest request) {
    List<Map<String, Object>> errors =
        List.of(ProblemDetailsFactory.validationError(exception.parameter(),
            LlmErrorCode.VALIDATION_INVALID_VALUE, Map.of("parameter", exception.parameter())));
    ProblemDetail problem =
        problem(
            HttpStatus.UNPROCESSABLE_ENTITY,
            "invalid-parameter",
            "Parámetro inválido",
            exception.getMessage(),
            request,
            LlmErrorCode.VALIDATION_ERROR,
            Map.of("parameter", exception.parameter()));
    problem.setProperty(ProblemDetailsFactory.ERRORS, errors);
    problem.setProperty(PROP_ERROR, "invalid_parameter");
    problem.setProperty("parameter", exception.parameter());
    return problem;
  }

  /** @param exception dominio fuera de la lista cerrada
   * @param request peticion en curso
   * @return 404 */
  @ExceptionHandler(UnknownConsumptionDomainException.class)
  ProblemDetail unknownDomain(
      UnknownConsumptionDomainException exception, HttpServletRequest request) {
    ProblemDetail problem =
        problem(
            HttpStatus.NOT_FOUND,
            "not-found",
            "No encontrado",
            exception.getMessage(),
            request,
            LlmErrorCode.LLM_CONSUMPTION_DOMAIN_UNKNOWN,
            Map.of());
    problem.setProperty(PROP_ERROR, "not_found");
    return problem;
  }

  /** @param exception proveedor sin uso ni despliegue conocido
   * @param request peticion en curso
   * @return 404 */
  @ExceptionHandler(UnknownConsumptionProviderException.class)
  ProblemDetail unknownProvider(
      UnknownConsumptionProviderException exception, HttpServletRequest request) {
    ProblemDetail problem =
        problem(
            HttpStatus.NOT_FOUND,
            "not-found",
            "No encontrado",
            exception.getMessage(),
            request,
            LlmErrorCode.LLM_CONSUMPTION_PROVIDER_UNKNOWN,
            Map.of());
    problem.setProperty(PROP_ERROR, "not_found");
    return problem;
  }

  /** @param exception monto negativo, con demasiados decimales o ilegible
   * @param request peticion en curso
   * @return 422 */
  @ExceptionHandler(InvalidConsumptionAmountException.class)
  ProblemDetail invalidAmount(
      InvalidConsumptionAmountException exception, HttpServletRequest request) {
    ProblemDetail problem =
        problem(
            HttpStatus.UNPROCESSABLE_ENTITY,
            "invalid-amount",
            "Monto inválido",
            exception.getMessage(),
            request,
            LlmErrorCode.LLM_INVALID_AMOUNT,
            Map.of());
    problem.setProperty(PROP_ERROR, "invalid_amount");
    return problem;
  }

  /** @param exception monto menor al minimo, por ejemplo a lo ya consumido
   * @param request peticion en curso
   * @return 422 con el menor monto que se habria aceptado */
  @ExceptionHandler(AmountBelowMinimumException.class)
  ProblemDetail amountBelowMinimum(
      AmountBelowMinimumException exception, HttpServletRequest request) {
    boolean credits = creditWrite(request);
    String minimum = credits
        ? CreditPresentationPolicy.convert(exception.minimumUsd(), RoundingMode.CEILING).credits()
        : ConsumptionFormat.usd(exception.minimumUsd());
    ProblemDetail problem =
        problem(
            HttpStatus.UNPROCESSABLE_ENTITY,
            "invalid-amount",
            "Monto inválido",
            exception.getMessage(),
            request,
            LlmErrorCode.LLM_AMOUNT_BELOW_MINIMUM,
            Map.of(credits ? "minimumCredits" : "minimumUsd", minimum));
    problem.setProperty(PROP_ERROR, "invalid_amount");
    problem.setProperty(credits ? "minimum_credits" : "minimum_usd", minimum);
    return problem;
  }

  /** @param exception la suma asignada superaria el total del curso
   * @param request peticion en curso
   * @return 409 con el dinero disponible */
  @ExceptionHandler(BudgetExceededException.class)
  ProblemDetail budgetExceeded(BudgetExceededException exception, HttpServletRequest request) {
    boolean credits = creditWrite(request);
    String available = credits
        ? CreditPresentationPolicy.convert(exception.availableUsd(), RoundingMode.FLOOR).credits()
        : ConsumptionFormat.usd(exception.availableUsd());
    ProblemDetail problem =
        problem(
            HttpStatus.CONFLICT,
            "budget-exceeded",
            credits ? "La asignación supera los Créditos disponibles del curso"
                : "La asignación supera el dinero disponible del curso",
            "La suma de lo asignado superaría el total del curso.",
            request,
            LlmErrorCode.LLM_ALLOCATION_EXCEEDS_BUDGET,
            Map.of(credits ? "availableCredits" : "availableUsd", available));
    problem.setProperty(PROP_ERROR, "budget_exceeded");
    problem.setProperty(credits ? "available_credits" : "available_usd", available);
    return problem;
  }

  /** @param exception clave de idempotencia con otro contenido o en curso
   * @param request peticion en curso
   * @return 409 */
  @ExceptionHandler(IdempotencyConflictException.class)
  ProblemDetail idempotencyConflict(
      IdempotencyConflictException exception, HttpServletRequest request) {
    ProblemDetail problem =
        problem(
            HttpStatus.CONFLICT,
            "idempotency-conflict",
            "Clave de idempotencia reutilizada con otro contenido",
            "La Idempotency-Key ya se usó con un payload distinto o sigue en curso.",
            request,
            LlmErrorCode.LLM_IDEMPOTENCY_KEY_REUSED,
            Map.of());
    problem.setProperty(PROP_ERROR, "idempotency_conflict");
    return problem;
  }

  /** @param exception falta de identidad o de rol
   * @param request peticion en curso
   * @return 401 o 403; cualquier otro estado se relanza para que lo resuelva Spring */
  @ExceptionHandler(ResponseStatusException.class)
  ProblemDetail status(ResponseStatusException exception, HttpServletRequest request) {
    ProblemDetail handled = byStatus(HttpStatus.valueOf(exception.getStatusCode().value()), request);
    if (handled == null) {
      throw exception;
    }
    return handled;
  }

  /** @param exception falla codificada de autenticación o de autorización
   * @param request peticion en curso
   * @return el mismo problema que para 401, 403 y 503; otros estados, la forma común */
  @ExceptionHandler(CodedException.class)
  ProblemDetail coded(CodedException exception, HttpServletRequest request) {
    ProblemDetail handled = byStatus(LlmErrorCode.statusOf(exception), request);
    return handled == null ? ProblemDetailsFactory.coded(exception, request) : handled;
  }

  private ProblemDetail byStatus(HttpStatus status, HttpServletRequest request) {
    if (status == HttpStatus.SERVICE_UNAVAILABLE) {
      logger.warn("Una dependencia del reparto de IA no responde");
      return unavailable(request);
    }
    if (status == HttpStatus.FORBIDDEN) {
      ProblemDetail problem =
          problem(
              status,
              "forbidden",
              "Acceso denegado",
              request.getRequestURI().startsWith("/api/llm/courses/")
                  ? "Se requiere autorización sobre la cohorte para consultar su consumo de IA."
                  : "Se requiere el rol ADMIN para consultar el consumo de IA.",
              request,
              LlmErrorCode.FORBIDDEN,
              Map.of());
      problem.setProperty(PROP_ERROR, "forbidden");
      return problem;
    }
    if (status != HttpStatus.UNAUTHORIZED) {
      return null;
    }
    ProblemDetail problem =
        problem(
            status,
            "unauthorized",
            "No autenticado",
            "Se requiere una sesión válida para consultar el consumo de IA.",
            request,
            LlmErrorCode.UNAUTHENTICATED,
            Map.of());
    problem.setProperty(PROP_ERROR, "unauthorized");
    return problem;
  }

  /** @param exception la base no responde
   * @param request peticion en curso
   * @return 503 sin detalles internos y con el tiempo de espera sugerido */
  @ExceptionHandler(DataAccessException.class)
  ProblemDetail dependencyUnavailable(
      DataAccessException exception, HttpServletRequest request) {
    logger.warn("Fallo la consulta de consumo de IA", exception);
    return unavailable(request);
  }

  private static ProblemDetail unavailable(HttpServletRequest request) {
    ProblemDetail problem =
        problem(
            HttpStatus.SERVICE_UNAVAILABLE,
            "dependency-unavailable",
            "Dependencia no disponible",
            "No se pudo consultar una dependencia. Reintentá en unos segundos.",
            request,
            LlmErrorCode.SERVICE_UNAVAILABLE,
            Map.of("retryAfterSeconds", RETRY_AFTER_SECONDS));
    problem.setProperty(PROP_ERROR, "dependency_unavailable");
    problem.setProperty("retry_after", RETRY_AFTER_SECONDS);
    return problem;
  }

  private static ProblemDetail problem(
      HttpStatus status,
      String slug,
      String title,
      String detail,
      HttpServletRequest request,
      LlmErrorCode code,
      Map<String, Object> params) {
    ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
    problem.setType(URI.create(TYPE_PREFIX + slug));
    problem.setTitle(title);
    problem.setInstance(URI.create(request.getRequestURI()));
    ProblemDetailsFactory.addCorrelation(problem, request);
    return ProblemDetailsFactory.decorate(problem, code.code(), params, List.of());
  }

  private static boolean creditWrite(HttpServletRequest request) {
    String path = request.getRequestURI();
    return path.endsWith("/credit-allocation") || path.endsWith("/top-ups/credits");
  }
}
