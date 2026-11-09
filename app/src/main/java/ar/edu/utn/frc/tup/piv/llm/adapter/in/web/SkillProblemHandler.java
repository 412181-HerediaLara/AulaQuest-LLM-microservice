package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.skill.SkillManagementService;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillContentRejected;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillMarkdownSanitizer;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillStateMachine;
import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

/** RFC 7807 mapping for the versioned skill surface. */
@RestControllerAdvice(assignableTypes = VersionedSkillsController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
public final class SkillProblemHandler {
  /** Params del rechazo de Cursos que se exponen en la 403 de skills. */
  private static final List<String> EXPOSED_FORBIDDEN_PARAMS = List.of("reason", "courseId");

  /** Creates the RFC 7807 handler. */
  @Autowired
  public SkillProblemHandler() {
  }

  /** Content rejection without Markdown/prompt echo.
   * @param exception safe rejection
   * @param request HTTP request
   * @return RFC 7807 problem
   */
  @ExceptionHandler(SkillContentRejected.class)
  ProblemDetail contentRejected(SkillContentRejected exception, HttpServletRequest request) {
    HttpStatus status = SkillMarkdownSanitizer.TOO_LARGE.equals(exception.code())
        ? HttpStatus.PAYLOAD_TOO_LARGE : HttpStatus.BAD_REQUEST;
    return problem(status, exception.code(), exception.ruleCode(), request);
  }

  /** Invalid request shape.
   * @param exception validation failure
   * @param request HTTP request
   * @return RFC 7807 problem
   */
  @ExceptionHandler(SkillManagementService.SkillRequestInvalidException.class)
  ProblemDetail requestInvalid(SkillManagementService.SkillRequestInvalidException exception,
      HttpServletRequest request) {
    return problem(HttpStatus.BAD_REQUEST, "SKILL_REQUEST_INVALID", null, request);
  }

  /** Missing skill or version.
   * @param exception not-found failure
   * @param request HTTP request
   * @return RFC 7807 problem
   */
  @ExceptionHandler(SkillManagementService.SkillNotFoundException.class)
  ProblemDetail notFound(SkillManagementService.SkillNotFoundException exception,
      HttpServletRequest request) {
    return problem(HttpStatus.NOT_FOUND, exception.getMessage(), null, request);
  }

  /** Optimistic/lifecycle conflict.
   * @param exception conflict failure
   * @param request HTTP request
   * @return RFC 7807 problem
   */
  @ExceptionHandler({
      SkillManagementService.SkillVersionConflictException.class,
      SkillStateMachine.SkillInvalidTransition.class})
  ProblemDetail conflict(Exception exception, HttpServletRequest request) {
    String code = exception instanceof SkillStateMachine.SkillInvalidTransition
        ? "SKILL_INVALID_TRANSITION" : "SKILL_VERSION_CONFLICT";
    return problem(HttpStatus.CONFLICT, code, null, request);
  }

  /** Semantic validation such as unavailable versions.
   * @param exception semantic failure
   * @param request HTTP request
   * @return RFC 7807 problem
   */
  @ExceptionHandler(SkillManagementService.SkillSemanticValidationException.class)
  ProblemDetail semantic(SkillManagementService.SkillSemanticValidationException exception,
      HttpServletRequest request) {
    return problem(HttpStatus.UNPROCESSABLE_ENTITY, "SKILL_SEMANTIC_VALIDATION", null, request);
  }

  /** Authorization failure.
   * @param exception authorization failure
   * @param request HTTP request
   * @return RFC 7807 problem
   */
  @ExceptionHandler(SkillManagementService.SkillForbiddenException.class)
  ProblemDetail forbidden(SkillManagementService.SkillForbiddenException exception,
      HttpServletRequest request) {
    ProblemDetail detail = problem(HttpStatus.FORBIDDEN, "SKILL_FORBIDDEN", null, request);
    if (exception.getCause() instanceof CodedException cause) {
      withParams(detail, cause);
    }
    return detail;
  }

  /** Courses/Gateway timeout or downstream server failure.
   * @param exception downstream failure
   * @param request HTTP request
   * @return RFC 7807 problem
   */
  @ExceptionHandler(SkillManagementService.SkillDependencyException.class)
  ProblemDetail dependency(SkillManagementService.SkillDependencyException exception,
      HttpServletRequest request) {
    return problem(HttpStatus.SERVICE_UNAVAILABLE, "SKILL_DEPENDENCY_FAILURE", null, request);
  }

  /** Maps authorization and downstream failures without leaking provider details.
   * @param exception HTTP status exception
   * @param request current request
   * @return RFC 7807 problem */
  @ExceptionHandler(ResponseStatusException.class)
  ProblemDetail status(ResponseStatusException exception, HttpServletRequest request) {
    HttpStatus status = HttpStatus.valueOf(exception.getStatusCode().value());
    String code = status.is5xxServerError() ? "SKILL_DEPENDENCY_FAILURE"
        : status == HttpStatus.FORBIDDEN ? "SKILL_FORBIDDEN" : "SKILL_REQUEST_INVALID";
    return problem(status, code, null, request);
  }

  /** Misma respuesta que para el estado equivalente de una excepción de estado.
   * @param exception falla codificada de autorización o de dependencia
   * @param request current request
   * @return RFC 7807 problem */
  @ExceptionHandler(CodedException.class)
  ProblemDetail coded(CodedException exception, HttpServletRequest request) {
    HttpStatus status = LlmErrorCode.statusOf(exception);
    String code = status.is5xxServerError() ? "SKILL_DEPENDENCY_FAILURE"
        : status == HttpStatus.FORBIDDEN ? "SKILL_FORBIDDEN" : "SKILL_REQUEST_INVALID";
    ProblemDetail detail = problem(status, code, null, request);
    if (status == HttpStatus.FORBIDDEN) {
      withParams(detail, exception);
    }
    return detail;
  }

  /** Propaga solo {@code reason} y {@code courseId} del rechazo de Cursos;
   * cualquier otro param queda fuera hasta que se decida exponerlo.
   * @param detail problema al que se agregan los params
   * @param cause falla codificada de origen */
  private static void withParams(ProblemDetail detail, CodedException cause) {
    Map<String, Object> exposed = new LinkedHashMap<>();
    for (String key : EXPOSED_FORBIDDEN_PARAMS) {
      Object value = cause.params().get(key);
      if (value != null) {
        exposed.put(key, value);
      }
    }
    if (!exposed.isEmpty()) {
      detail.setProperty(ProblemDetailsFactory.PARAMS, exposed);
    }
  }

  private ProblemDetail problem(HttpStatus status, String code, String rule,
      HttpServletRequest request) {
    ProblemDetail detail = ProblemDetail.forStatus(status);
    detail.setTitle("Skill request failed");
    detail.setDetail(code);
    detail.setProperty("code", code);
    if (rule != null) {
      detail.setProperty("rule", rule);
    }
    detail.setProperty("requestId", request.getHeader("X-Request-Id"));
    return ProblemDetailsFactory.decorate(detail, code);
  }
}
