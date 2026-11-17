package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.market;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ProblemDetailsFactory;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketChannelException;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketChannelException.Code;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.IdempotencyConflictException;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.RecoverableDataAccessException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/** RFC 7807 errors of the candidate B8 channel: a stable code and a
 * retry hint; messages, SQL and stack traces stay in the logs. Unknown
 * failures are unknown outcomes, never client conflicts. */
@Order(Ordered.HIGHEST_PRECEDENCE)
@ConditionalOnProperty(name = "llm.credits.market.enabled", havingValue = "true")
@RestControllerAdvice(assignableTypes = {MarketCreditChannelController.class, MarketReplenishmentChannelController.class})
public class MarketCreditChannelAdvice {
  /** Retry hint extension. */
  private static final String RETRYABLE = "retryable";
  /** Type and request id only. */
  private final Logger logger;

  /** Creates the scoped advice. */
  public MarketCreditChannelAdvice() {
    logger = LoggerFactory.getLogger(MarketCreditChannelAdvice.class);
  }

  /** @param failure typed channel rejection
   * @param request causal request
   * @return stable contract error */
  @ExceptionHandler(MarketChannelException.class)
  public ProblemDetail rejected(MarketChannelException failure, HttpServletRequest request) {
    logger.info("Credit market rejection request_id={} code={}", MDC.get(TraceContext.REQUEST_ID_MDC_KEY), failure.code());
    return rejection(failure.code(), request);
  }

  /** @param code stable financial rejection
   * @param request causal request
   * @return shared problem response for the human and technical market commands */
  public static ProblemDetail rejection(Code code, HttpServletRequest request) {
    return problem(status(code), code, request);
  }

  /** @param request causal request
   * @return same order identity with different terms */
  @ExceptionHandler(IdempotencyConflictException.class)
  public ProblemDetail conflict(HttpServletRequest request) {
    return problem(HttpStatus.CONFLICT, Code.IDEMPOTENCY_CONFLICT, request);
  }

  /** Client input only: an IllegalArgumentException from a core invariant
   * is an internal failure, so it falls to {@link #unexpected}.
   * @param failure malformed body, identifier or parameter
   * @param request causal request
   * @return validation error without parser details */
  @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class,
      MissingServletRequestParameterException.class})
  public ProblemDetail invalid(Exception failure, HttpServletRequest request) {
    logger.info("Credit market invalid request request_id={} type={}", MDC.get(TraceContext.REQUEST_ID_MDC_KEY),
        failure.getClass().getSimpleName());
    return problem(HttpStatus.BAD_REQUEST, Code.INVALID_REQUEST, request);
  }

  /** @param failure transient persistence failure
   * @param request causal request
   * @return unknown outcome; the caller queries by order before acting again */
  @ExceptionHandler({TransientDataAccessException.class, RecoverableDataAccessException.class,
      DataAccessResourceFailureException.class, TransactionException.class})
  public ProblemDetail unavailable(Exception failure, HttpServletRequest request) {
    logger.warn("Credit market store unavailable request_id={} type={}", MDC.get(TraceContext.REQUEST_ID_MDC_KEY),
        failure.getClass().getSimpleName());
    var problem = ProblemDetailsFactory.build(HttpStatus.SERVICE_UNAVAILABLE, "Resultado desconocido; consultar por orden",
        "credit_market_unavailable", request);
    problem.setProperty(RETRYABLE, true);
    return problem;
  }

  /** @param failure unexpected failure
   * @param request causal request
   * @return unknown outcome, never presented as a client conflict */
  @ExceptionHandler(RuntimeException.class)
  public ProblemDetail unexpected(RuntimeException failure, HttpServletRequest request) {
    logger.error("Credit market unexpected failure request_id={} type={}", MDC.get(TraceContext.REQUEST_ID_MDC_KEY),
        failure.getClass().getSimpleName(), failure);
    var problem = ProblemDetailsFactory.build(HttpStatus.INTERNAL_SERVER_ERROR, "Resultado desconocido; consultar por orden",
        "credit_market_internal_error", request);
    problem.setProperty(RETRYABLE, false);
    return problem;
  }

  private static ProblemDetail problem(HttpStatus status, Code code, HttpServletRequest request) {
    var problem = ProblemDetailsFactory.build(status, code.name(), code.name().toLowerCase(Locale.ROOT), request);
    problem.setProperty(RETRYABLE, code.retryable());
    return problem;
  }

  static HttpStatus status(Code code) {
    return switch (code) {
      case CALLER_NOT_AUTHORIZED, CONTEXT_MISMATCH, REQUESTER_NOT_AUTHORIZED -> HttpStatus.FORBIDDEN;
      case CONTEXT_NOT_FOUND, CAPACITY_POOL_NOT_FOUND, ORDER_NOT_FOUND -> HttpStatus.NOT_FOUND;
      case PAYMENT_HELD, PAYMENT_RELEASED, PAYMENT_EVIDENCE_MISMATCH -> HttpStatus.UNPROCESSABLE_ENTITY;
      case PAYMENT_UNVERIFIABLE, REQUESTER_UNVERIFIABLE -> HttpStatus.SERVICE_UNAVAILABLE;
      case INVALID_REQUEST -> HttpStatus.BAD_REQUEST;
      default -> HttpStatus.CONFLICT;
    };
  }
}
