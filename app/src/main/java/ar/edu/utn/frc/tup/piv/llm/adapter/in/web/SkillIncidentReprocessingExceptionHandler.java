package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.application.exception.SkillIncidentReprocessingException;
import ar.edu.utn.frc.tup.piv.llm.application.service.SkillIncidentReprocessingService;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** RFC 7807 mapping for administrative skill incident reprocessing. */
@RestControllerAdvice(assignableTypes = SkillIncidentReprocessingController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
public class SkillIncidentReprocessingExceptionHandler {
  /** Creates the RFC 7807 advice for the reprocessing endpoint. */
  @Autowired
  public SkillIncidentReprocessingExceptionHandler() {
  }

  /** Maps stable use case failures to the public HTTP contract.
   * @param exception domain failure
   * @param request current HTTP request
   * @return safe problem response
   */
  @ExceptionHandler(SkillIncidentReprocessingException.class)
  ProblemDetail reprocessingFailure(
      SkillIncidentReprocessingException exception, HttpServletRequest request) {
    HttpStatus status = statusFor(exception.code());
    ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, exception.getMessage());
    problem.setTitle(status.getReasonPhrase());
    problem.setType(URI.create("urn:tpi:llm:problem:skill-incident-reprocessing"));
    problem.setInstance(URI.create(request.getRequestURI()));
    problem.setProperty("error", exception.code().toLowerCase(Locale.ROOT));
    return ProblemDetailsFactory.decorate(problem, exception.code());
  }

  private static HttpStatus statusFor(String code) {
    return switch (code) {
      case SkillIncidentReprocessingService.INCIDENT_NOT_FOUND,
          SkillIncidentReprocessingService.SKILL_VERSION_NOT_FOUND,
          SkillIncidentReprocessingService.ATTEMPT_NOT_FOUND -> HttpStatus.NOT_FOUND;
      case SkillIncidentReprocessingService.REPROCESS_REQUEST_INVALID -> HttpStatus.BAD_REQUEST;
      case SkillIncidentReprocessingService.INCIDENT_NOT_REPROCESSABLE,
          SkillIncidentReprocessingService.SKILL_VERSION_NOT_INVOCABLE,
          SkillIncidentReprocessingService.REPROCESSING_ALREADY_OPEN -> HttpStatus.CONFLICT;
      default -> HttpStatus.INTERNAL_SERVER_ERROR;
    };
  }
}
