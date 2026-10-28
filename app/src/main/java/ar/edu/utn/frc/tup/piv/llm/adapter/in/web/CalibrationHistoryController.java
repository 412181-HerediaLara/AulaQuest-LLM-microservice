package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.HumanPrincipalSupport;
import ar.edu.utn.frc.tup.piv.llm.application.calibration.CalibrationBudgetService;
import ar.edu.utn.frc.tup.piv.llm.application.calibration.CalibrationResourceAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationAuditPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationAuditPort.AuditQuery;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftPort.CalibrationRunSummary;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunHistoryPort;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Course-scoped, teacher-authorized calibration history. */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}")
public class CalibrationHistoryController {

  /** Authorization rule for these endpoints. */
  private static final String AUTHZ_PERMISSION_LLM_CALIBRATION_READ = "llm.calibrations.read";
  /** HTTP correlation header names. */
  private static final String REQUEST_ID_HEADER = "X-Request-Id";
  /** W3C trace correlation header name. */
  private static final String TRACEPARENT_HEADER = "traceparent";
  /** Stable resource-not-found code. */
  private static final String RESOURCE_NOT_FOUND = "CALIBRATION_RESOURCE_NOT_FOUND";
  /** Stable invalid request code. */
  private static final String INVALID_REQUEST = "DRAFT_REQUEST_INVALID";
  /** Maximum allowable page size for history and audit listings. */
  private static final int MAX_PAGE_SIZE = 100;
  /** Default page size when omitted in query parameters. */
  private static final int DEFAULT_PAGE_SIZE = 20;
  /** Centralized resource authorization policy. */
  private final CalibrationResourceAuthorization authorization;
  /** Read-only run history query port. */
  private final CalibrationRunHistoryPort runs;
  /** Budget and institutional limits query service. */
  private final CalibrationBudgetService budget;
  /** Append-only audit read port. */
  private final CalibrationAuditPort audit;

  /**
   * Constructs the controller with required collaborators.
   *
   * @param authorizationParam centralized course authorization
   * @param runsParam course run read model
   * @param budgetParam budget and limits query service
   * @param auditParam audit read model
   */
  public CalibrationHistoryController(
      CalibrationResourceAuthorization authorizationParam, CalibrationRunHistoryPort runsParam,
      CalibrationBudgetService budgetParam, CalibrationAuditPort auditParam) {
    this.authorization = authorizationParam;
    this.runs = runsParam;
    this.budget = budgetParam;
    this.audit = auditParam;
  }

  /** @param courseId academic scope
   * @param page zero-based page number
   * @param size maximum number of runs
   * @param requestId request correlation identifier
   * @param traceparent W3C trace context
   * @return safe run history */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_CALIBRATION_READ,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @GetMapping("/calibration-history")
  public HistoryPage list(
      @PathVariable UUID courseId,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "20") int size,
      @RequestHeader(REQUEST_ID_HEADER) String requestId,
      @RequestHeader(value = TRACEPARENT_HEADER, required = false) String traceparent) {
    validatePaging(page, size);
    CallerIdentity actor = HumanPrincipalSupport.requireUser();
    authorization.requireCourseTeacher(courseId, actor);
    long offset = Math.multiplyExact((long) page, size);
    List<CalibrationRunSummary> items = runs.findByCourse(courseId, size, offset);
    return new HistoryPage(items.stream().map(HistoryItem::from).toList(),
        page, size, runs.countByCourse(courseId));
  }

  /**
   * Reads a safe run status through the course-scoped route.
   * @param courseId academic scope
   * @param runId calibration run identifier
   * @param requestId request correlation identifier
   * @param traceparent W3C trace context
   * @return safe calibration run status projection
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_CALIBRATION_READ,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @GetMapping("/calibration-runs/{runId}")
  public RunStatus getRun(
      @PathVariable UUID courseId, @PathVariable UUID runId,
      @RequestHeader(REQUEST_ID_HEADER) String requestId,
      @RequestHeader(value = TRACEPARENT_HEADER, required = false) String traceparent) {
    authorization.requireCourseTeacher(courseId, HumanPrincipalSupport.requireUser());
    CalibrationRunSummary run = runs.findByCourseAndRun(courseId, runId)
        .orElseThrow(() -> new ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException(
            RESOURCE_NOT_FOUND));
    return new RunStatus(run.id(), run.state(), run.progress(), run.failureCode());
  }

  /**
   * Safe calibration run status projection.
   *
   * @param id run identifier
   * @param state lifecycle state
   * @param progress progress percentage
   * @param failureCode failure error code if terminated
   */
  public record RunStatus(@JsonProperty("id") UUID id, @JsonProperty("state") String state,
      @JsonProperty("progress") int progress, @JsonProperty("failure_code") String failureCode) { }

  /**
   * Explicitly rejects cancellation after authorization, preserving run state.
   *
   * @param courseId academic scope
   * @param runId calibration run identifier
   * @param requestId request correlation identifier
   * @param traceparent W3C trace context
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.calibration.write",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping("/calibration-runs/{runId}/cancellation")
  public void rejectCancellation(
      @PathVariable UUID courseId, @PathVariable UUID runId,
      @RequestHeader(REQUEST_ID_HEADER) String requestId,
      @RequestHeader(value = TRACEPARENT_HEADER, required = false) String traceparent) {
    authorization.requireCourseMutation(courseId, HumanPrincipalSupport.requireUser());
    runs.findByCourseAndRun(courseId, runId)
        .orElseThrow(() -> new ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException(
            RESOURCE_NOT_FOUND));
    throw LlmErrorCode.CALIBRATION_CANCELLATION_UNSUPPORTED.exception(
        "CALIBRATION_CANCELLATION_UNSUPPORTED");
  }

  /**
   * Reads the effective institutional policy for an authorized course.
   * @param courseId academic scope
   * @param requestId request correlation identifier
   * @param traceparent W3C trace context
   * @return effective policy
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_CALIBRATION_READ,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @GetMapping("/calibration-limits")
  public CalibrationWireDtos.CalibrationLimitsResponse limits(
      @PathVariable UUID courseId, @RequestHeader(REQUEST_ID_HEADER) String requestId,
      @RequestHeader(value = TRACEPARENT_HEADER, required = false) String traceparent) {
    authorization.requireCourseTeacher(courseId, HumanPrincipalSupport.requireUser());
    var policy = budget.findEffectivePolicy(courseId).orElseThrow(
        ar.edu.utn.frc.tup.piv.llm.application.exception.CalibrationPolicyNotConfiguredException::new);
    return CalibrationWireDtos.limits(policy);
  }

  /**
   * Reads a safe page of audit metadata for an authorized course teacher.
   * @param courseId academic scope
   * @param criteria audit filters and paging
   * @param requestId request correlation identifier
   * @param traceparent W3C trace context
   * @return safe audit event page response
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_CALIBRATION_READ,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @GetMapping("/audit-events")
  public CalibrationWireDtos.AuditPageResponse courseAudit(
      @PathVariable UUID courseId,
      AuditQueryParams criteria,
      @RequestHeader(REQUEST_ID_HEADER) String requestId,
      @RequestHeader(value = TRACEPARENT_HEADER, required = false) String traceparent) {
    int page = criteria.page();
    int size = criteria.size();
    validatePaging(page, size);
    authorization.requireCourseTeacher(courseId, HumanPrincipalSupport.requireUser());
    return CalibrationWireDtos.auditPage(
        audit.findByCourse(courseId,
            new AuditQuery(criteria.from(), criteria.to(), criteria.action(), page, size)));
  }

  /** @param from inclusive start of the time range
   * @param to exclusive end of the time range
   * @param action optional action filter
   * @param page zero-based page number
   * @param size bounded page size */
  public record AuditQueryParams(
      Instant from,
      Instant to,
      String action,
      Integer page,
      Integer size) {
    /**
     * Compact constructor setting defaults.
     */
    public AuditQueryParams {
      if (page == null) {
        page = 0;
      }
      if (size == null) {
        size = DEFAULT_PAGE_SIZE;
      }
    }
  }

  private static void validatePaging(int page, int size) {
    if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
      throw ProblemDetailsFactory.invalidFields(
          INVALID_REQUEST, ProblemDetailsFactory.pagingErrors(page, size, MAX_PAGE_SIZE));
    }
  }

  /** @param identity run identity fields
   * @param outcome run outcome fields
   * @param timestamps run lifecycle timestamps */
  public record HistoryItem(
      @JsonUnwrapped RunIdentity identity,
      @JsonUnwrapped RunOutcome outcome,
      @JsonUnwrapped RunTimestamps timestamps) {
    private static HistoryItem from(CalibrationRunSummary run) {
      return new HistoryItem(
          new RunIdentity(run.id(), run.state(), run.stage(), run.rubricVersionId()),
          new RunOutcome(run.goldenSetVersionId(), run.progress(), run.maeFinal(),
              run.maxIndividualError(), run.failureCode()),
          new RunTimestamps(run.createdAt(), run.finishedAt()));
    }
  }

  /** @param id run identifier
   * @param state lifecycle state
   * @param stage run scope stage
   * @param rubricVersionId rubric source version */
  public record RunIdentity(
      @JsonProperty("id") UUID id,
      @JsonProperty("state") String state,
      @JsonProperty("stage") String stage,
      @JsonProperty("rubric_version_id") UUID rubricVersionId) {
  }

  /** @param goldenSetVersionId golden set source version
   * @param progress progress percentage
   * @param maeFinal final mean absolute error
   * @param maxIndividualError maximum individual error
   * @param failureCode safe terminal error code */
  public record RunOutcome(
      @JsonProperty("golden_set_version_id") UUID goldenSetVersionId,
      @JsonProperty("progress") int progress,
      @JsonProperty("mae_final") BigDecimal maeFinal,
      @JsonProperty("max_individual_error") Integer maxIndividualError,
      @JsonProperty("failure_code") String failureCode) {
  }

  /** @param createdAt creation timestamp
   * @param finishedAt completion timestamp */
  public record RunTimestamps(
      @JsonProperty("created_at") Instant createdAt,
      @JsonProperty("finished_at") Instant finishedAt) {
  }

  /**
   * Paged run history.
   *
   * @param items safe run summaries
   * @param page page number
   * @param size page size
   * @param totalElements matching run count
   */
  public record HistoryPage(
      List<HistoryItem> items,
      @JsonProperty("page") int page,
      @JsonProperty("size") int size,
      @JsonProperty("total_elements") long totalElements) {
    /**
     * Compact constructor defensively copying items.
     */
    public HistoryPage {
      items = List.copyOf(items);
    }
  }
}
