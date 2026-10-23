package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.application.requiredresource.SynchronizeRequiredResourceSnapshotUseCase;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** RFC 7807 mapping for the required-resource HTTP surface. */
@RestControllerAdvice(assignableTypes = RequiredResourceController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
public final class RequiredResourceProblemHandler {
  /** RFC 7807 property carrying the request correlation id. */
  private static final String REQUEST_ID = "X-Request-Id";
  /** Short code for a divergent source version. */
  private static final String VERSION_CONFLICT = "REQUIRED_RESOURCE_VERSION_CONFLICT";
  /** Short code for an inconsistent snapshot without a specific code. */
  private static final String SYNC_INVALID = "SYNC_BATCH_INVALID";
  /** Short code for a transient calibration read failure. */
  private static final String UNAVAILABLE = "CALIBRATION_STATUS_UNAVAILABLE";
  /** Short code for a missing or blank mandatory correlation header. */
  private static final String CORRELATION_MISSING = "REQUIRED_CORRELATION_HEADER_MISSING";

  /** Creates the RFC 7807 handler for the required-resource surface. */
  @Autowired
  public RequiredResourceProblemHandler() {
  }

  /** Maps a divergent source version to 409.
   * @param exception divergent version
   * @param request current request
   * @return 409 problem detail */
  @ExceptionHandler(SynchronizeRequiredResourceSnapshotUseCase.VersionConflictException.class)
  ProblemDetail versionConflict(
      SynchronizeRequiredResourceSnapshotUseCase.VersionConflictException exception,
      HttpServletRequest request) {
    return problem(HttpStatus.CONFLICT, VERSION_CONFLICT, exception, request);
  }

  /** Maps an inconsistent snapshot to 400.
   * @param exception inconsistent snapshot
   * @param request current request
   * @return 400 problem detail */
  @ExceptionHandler(SynchronizeRequiredResourceSnapshotUseCase.SyncInvalidException.class)
  ProblemDetail syncInvalid(
      SynchronizeRequiredResourceSnapshotUseCase.SyncInvalidException exception,
      HttpServletRequest request) {
    String code = exception.getMessage() == null ? SYNC_INVALID : exception.getMessage();
    return problem(HttpStatus.BAD_REQUEST, code, exception, request);
  }

  /** Maps a transient calibration read failure to 503 without leaking details.
   * @param exception transient persistence failure
   * @param request current request
   * @return 503 problem detail */
  @ExceptionHandler(DataAccessException.class)
  ProblemDetail calibrationUnavailable(DataAccessException exception, HttpServletRequest request) {
    return problem(HttpStatus.SERVICE_UNAVAILABLE, UNAVAILABLE, exception, request);
  }

  /** Maps a missing or blank mandatory correlation header to 400.
   * @param exception absent correlation header
   * @param request current request
   * @return 400 problem detail */
  @ExceptionHandler(RequiredResourceController.MissingCorrelationHeaderException.class)
  ProblemDetail correlationHeaderMissing(
      RequiredResourceController.MissingCorrelationHeaderException exception,
      HttpServletRequest request) {
    ProblemDetail detail =
        problem(HttpStatus.BAD_REQUEST, CORRELATION_MISSING, exception, request);
    detail.setProperty("header", exception.getMessage());
    return detail;
  }

  private static ProblemDetail problem(
      HttpStatus status, String code, Throwable cause, HttpServletRequest request) {
    ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, code);
    problem.setProperty("code", code);
    problem.setProperty("requestId", request.getHeader(REQUEST_ID));
    problem.setProperty("reason", cause.getClass().getSimpleName());
    return ProblemDetailsFactory.decorate(problem, code);
  }
}
