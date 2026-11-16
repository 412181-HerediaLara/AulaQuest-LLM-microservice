package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.market.MarketCreditChannelAdvice;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CheckpointRejectedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FundingRequestRejectedException;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketChannelException;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.IdempotencyConflictException;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.InvalidConsumptionAmountException;
import ar.edu.utn.frc.tup.p4.authz.PermissionDeniedException;
import ar.edu.utn.frc.tup.p4.authz.UsersUnavailableException;
import ar.edu.utn.frc.tup.p4.authz.PermissionSourceRejectedException;
import jakarta.servlet.http.HttpServletRequest;
import java.sql.SQLException;
import java.util.NoSuchElementException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.RecoverableDataAccessException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

/** Public errors for the additive economic contracts only.
 * Every mapped failure is logged with its request id, so an
 * internal defect is not mistaken for a client error. */
@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice(assignableTypes = {CreditFundingController.class, CreditEconomyController.class,
    MarketPoolController.class, ManagedCreditController.class, MarketWithdrawalController.class})
public class CreditEconomyAdvice {
  /** SQLSTATE of a CHECK violation, also raised by the credit functions. */
  private static final String CHECK_VIOLATION = "23514";
  /** Type and request id only; clients never see the message. */
  private final Logger logger;
  /** Creates the scoped advice. */
  public CreditEconomyAdvice() {
    logger = LoggerFactory.getLogger(CreditEconomyAdvice.class);
  }

  /** @param failure rejected command or invariant
   * @param request causal HTTP request
   * @return non-sensitive validation error */
  @ExceptionHandler({IllegalArgumentException.class, InvalidConsumptionAmountException.class})
  public ProblemDetail invalid(RuntimeException failure, HttpServletRequest request) {
    logger.info("Credit request rejected as invalid request_id={} type={} reason={}", requestId(),
        failure.getClass().getSimpleName(), failure.getMessage());
    logger.debug("Credit request rejection detail request_id={}", requestId(), failure);
    return ProblemDetailsFactory.build(HttpStatus.BAD_REQUEST, "Solicitud económica inválida", "credit_request_invalid", request);
  }

  /** @param failure state, version or capacity conflict
   * @param request causal HTTP request
   * @return public state/version/capacity conflict */
  @ExceptionHandler(IllegalStateException.class)
  public ProblemDetail conflict(IllegalStateException failure, HttpServletRequest request) {
    logger.warn("Credit command conflict request_id={} type={} reason={}", requestId(),
        failure.getClass().getSimpleName(), failure.getMessage());
    logger.debug("Credit command conflict detail request_id={}", requestId(), failure);
    return stateConflict(request);
  }

  /** @param failure funding request refused for a reason the teacher can act on
   * @param request causal HTTP request
   * @return conflict whose code names the reason, never the credential */
  @ExceptionHandler(FundingRequestRejectedException.class)
  public ProblemDetail fundingRejected(FundingRequestRejectedException failure, HttpServletRequest request) {
    logger.info("Funding request rejected request_id={} reason={}", requestId(), failure.reason());
    return switch (failure.reason()) {
      case CREDENTIAL_UNAVAILABLE -> ProblemDetailsFactory.build(HttpStatus.CONFLICT,
          "La clave personal no está disponible o cambió", "credit_funding_credential_unavailable", request);
      case LIMITS_REQUIRED -> ProblemDetailsFactory.build(HttpStatus.CONFLICT,
          "Falta configurar el límite de financiación de la cohorte o del grupo de respaldo",
          "credit_funding_limits_required", request);
      case LIMIT_EXHAUSTED -> ProblemDetailsFactory.build(HttpStatus.CONFLICT,
          "El monto supera el límite de financiación disponible", "credit_funding_limit_exhausted", request);
    };
  }

  /** @param failure checkpoint refused by a known precondition
   * @param request causal HTTP request
   * @return conflict whose code names the precondition */
  @ExceptionHandler(CheckpointRejectedException.class)
  public ProblemDetail checkpointRejected(CheckpointRejectedException failure, HttpServletRequest request) {
    logger.info("Credit checkpoint rejected request_id={} reason={}", requestId(), failure.reason());
    return switch (failure.reason()) {
      case REFERENCE_CONFLICT -> ProblemDetailsFactory.build(HttpStatus.CONFLICT,
          "La cohorte ya tiene un checkpoint con otra referencia", "credit_checkpoint_conflict", request);
      case ORGANIZATION_UNVERIFIED -> ProblemDetailsFactory.build(HttpStatus.CONFLICT,
          "LLM todavía no registró la organización de la cohorte", "credit_checkpoint_organization_unverified",
          request);
    };
  }

  /** A check violation (SQLSTATE 23514) is a precondition the database
   * enforced, e.g. a checkpoint racing another one; any other integrity
   * failure is still an internal error.
   * @param failure integrity violation raised by persistence
   * @param request causal HTTP request
   * @return state conflict for 23514, internal error otherwise */
  @ExceptionHandler(DataIntegrityViolationException.class)
  public ProblemDetail integrity(DataIntegrityViolationException failure, HttpServletRequest request) {
    if (failure.getMostSpecificCause() instanceof SQLException sql && CHECK_VIOLATION.equals(sql.getSQLState())) {
      logger.warn("Credit precondition enforced by persistence request_id={} type={}", requestId(),
          failure.getClass().getSimpleName());
      return stateConflict(request);
    }
    return internal(failure, request);
  }

  /** @param failure concurrent duplicate of the same durable identity
   * @param request causal HTTP request
   * @return conflict: a replay with the same key returns the original result */
  @ExceptionHandler(DuplicateKeyException.class)
  public ProblemDetail duplicate(DuplicateKeyException failure, HttpServletRequest request) {
    logger.warn("Credit command raced on a durable identity request_id={} type={}", requestId(),
        failure.getClass().getSimpleName());
    return stateConflict(request);
  }

  /** @param request causal request
   * @return same key with changed economic terms */
  @ExceptionHandler(IdempotencyConflictException.class)
  public ProblemDetail idempotency(HttpServletRequest request) {
    return stateConflict(request);
  }

  /** @param failure financial order rejection
   * @param request causal request
   * @return the same stable contract as the technical channel */
  @ExceptionHandler(MarketChannelException.class)
  public ProblemDetail market(MarketChannelException failure, HttpServletRequest request) {
    return MarketCreditChannelAdvice.rejection(failure.code(), request);
  }

  /** @param request causal HTTP request
   * @return uniform missing-resource error */
  @ExceptionHandler(NoSuchElementException.class)
  public ProblemDetail missing(HttpServletRequest request) {
    return ProblemDetailsFactory.build(HttpStatus.NOT_FOUND, "Recurso inexistente", "credit_resource_not_found", request);
  }

  /** @param failure transient persistence or permission dependency failure
   * @param request causal HTTP request
   * @return retryable unavailability, without SQL details */
  @ExceptionHandler({TransientDataAccessException.class, RecoverableDataAccessException.class,
      DataAccessResourceFailureException.class, TransactionException.class, UsersUnavailableException.class,
      PermissionSourceRejectedException.class})
  public ProblemDetail unavailable(Exception failure, HttpServletRequest request) {
    logger.warn("Credit persistence or permission dependency unavailable request_id={} type={}", requestId(),
        failure.getClass().getSimpleName());
    return ProblemDetailsFactory.build(HttpStatus.SERVICE_UNAVAILABLE, "Persistencia económica no disponible",
        "credit_store_unavailable", request);
  }

  /** @param failure non-transient failure: invalid data or broken invariant
   * @param request causal HTTP request
   * @return internal error, never presented as a retryable outage */
  @ExceptionHandler(DataAccessException.class)
  public ProblemDetail internal(DataAccessException failure, HttpServletRequest request) {
    logger.error("Credit persistence rejected the operation request_id={} type={}", requestId(),
        failure.getClass().getSimpleName(), failure);
    return ProblemDetailsFactory.build(HttpStatus.INTERNAL_SERVER_ERROR, "Error interno de la economía de Créditos",
        "credit_internal_error", request);
  }

  /** @param request causal HTTP request
   * @return safe effective-permission rejection */
  @ExceptionHandler(PermissionDeniedException.class)
  public ProblemDetail denied(HttpServletRequest request) {
    return ProblemDetailsFactory.build(HttpStatus.FORBIDDEN, "Falta el permiso efectivo requerido", "credit_permission_denied", request);
  }

  private static ProblemDetail stateConflict(HttpServletRequest request) {
    return ProblemDetailsFactory.build(HttpStatus.CONFLICT, "Estado, versión o capacidad incompatibles", "credit_state_conflict", request);
  }

  private static String requestId() {
    return MDC.get(TraceContext.REQUEST_ID_MDC_KEY);
  }
}
