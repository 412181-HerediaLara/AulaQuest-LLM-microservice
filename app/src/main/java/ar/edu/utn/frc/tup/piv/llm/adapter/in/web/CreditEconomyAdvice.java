package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.p4.authz.PermissionDeniedException;
import ar.edu.utn.frc.tup.p4.authz.UsersUnavailableException;
import ar.edu.utn.frc.tup.p4.authz.PermissionSourceRejectedException;
import jakarta.servlet.http.HttpServletRequest;
import java.util.NoSuchElementException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Public errors for the additive economic contracts only. */
@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice(assignableTypes = {CreditFundingController.class, CreditEconomyController.class})
public class CreditEconomyAdvice {
  /** Infrastructure diagnostics without private exception messages. */
  private final Logger logger;
  /** Creates the scoped advice. */
  public CreditEconomyAdvice() {
    logger = LoggerFactory.getLogger(CreditEconomyAdvice.class);
  }

  /** @param request causal HTTP request
   * @return non-sensitive validation error */
  @ExceptionHandler(IllegalArgumentException.class)
  public ProblemDetail invalid(HttpServletRequest request) {
    return ProblemDetailsFactory.build(HttpStatus.BAD_REQUEST, "Solicitud económica inválida", "credit_request_invalid", request);
  }

  /** @param request causal HTTP request
   * @return public state/version/capacity conflict */
  @ExceptionHandler(IllegalStateException.class)
  public ProblemDetail conflict(HttpServletRequest request) {
    return ProblemDetailsFactory.build(HttpStatus.CONFLICT, "Estado, versión o capacidad incompatibles", "credit_state_conflict", request);
  }

  /** @param request causal HTTP request
   * @return uniform missing-resource error */
  @ExceptionHandler(NoSuchElementException.class)
  public ProblemDetail missing(HttpServletRequest request) {
    return ProblemDetailsFactory.build(HttpStatus.NOT_FOUND, "Recurso inexistente", "credit_resource_not_found", request);
  }

  /** @param request causal HTTP request
   * @return recoverable persistence failure, without SQL details */
  @ExceptionHandler({DataAccessException.class, TransactionException.class, UsersUnavailableException.class,
      PermissionSourceRejectedException.class})
  public ProblemDetail unavailable(HttpServletRequest request) {
    logger.warn("Credit persistence or permission dependency unavailable");
    return ProblemDetailsFactory.build(HttpStatus.SERVICE_UNAVAILABLE, "Persistencia económica no disponible",
        "credit_store_unavailable", request);
  }

  /** @param request causal HTTP request
   * @return safe effective-permission rejection */
  @ExceptionHandler(PermissionDeniedException.class)
  public ProblemDetail denied(HttpServletRequest request) {
    return ProblemDetailsFactory.build(HttpStatus.FORBIDDEN, "Falta el permiso efectivo requerido", "credit_permission_denied", request);
  }
}
