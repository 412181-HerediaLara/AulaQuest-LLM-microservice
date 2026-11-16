package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.CalibrationMetricsResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.ChallengeCalibrationDraftRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.ChallengeCalibrationRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.RebaseRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationHierarchyService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationMetricsService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationRebaseService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ChallengeCalibrationService;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** HTTP facade for course-partitioned hierarchical calibration workflows. */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseCohorteId}")
public class HierarchicalCalibrationController {
  /** Challenge draft use case. */
  private final ChallengeCalibrationService challenges;
  /** Hierarchy query use case. */
  private final CalibrationHierarchyService hierarchy;
  /** Rebase use case. */
  private final CalibrationRebaseService rebaseService;
  /** Metrics query use case. */
  private final CalibrationMetricsService metricsService;
  /** Caller identity resolver. */
  private final GoldenSetAuthorization identity;
  /** Course membership authorization. */
  private final CourseAuthorization courses;

  HierarchicalCalibrationController(ChallengeCalibrationService challengesParam,
      CalibrationHierarchyService hierarchyParam, CalibrationRebaseService rebaseParam,
      CalibrationMetricsService metricsParam, GoldenSetAuthorization identityParam,
      CourseAuthorization coursesParam) {
    challenges = challengesParam;
    hierarchy = hierarchyParam;
    rebaseService = rebaseParam;
    metricsService = metricsParam;
    identity = identityParam;
    courses = coursesParam;
  }

  /** Creates a challenge draft.
   * @param courseCohorteId course partition
   * @param request creation input
   * @return created overlay */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.calibration.write",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping("/challenge-calibrations")
  public ResponseEntity<?> create(@PathVariable UUID courseCohorteId,
      @RequestBody ChallengeCalibrationRequest request) {
    var actor = authorizeMutation(courseCohorteId);
    var result = challenges.create(courseCohorteId, request.challengeId(), request.baselineRunId(), actor);
    return ResponseEntity.ok(result);
  }

  /** Updates a challenge draft.
   * @param courseCohorteId course partition
   * @param challengeId challenge identifier
   * @param request draft input
   * @return updated overlay */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.calibration.write",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PutMapping("/challenge-calibrations/{challengeId}/draft")
  public ResponseEntity<?> draft(@PathVariable UUID courseCohorteId, @PathVariable UUID challengeId,
      @RequestBody ChallengeCalibrationDraftRequest request) {
    var actor = authorizeMutation(courseCohorteId);
    var draft = new ar.edu.utn.frc.tup.piv.llm.application.model.ChallengeCalibrationDraft(
        request.skills() == null ? null : request.skills().stream()
            .map(skill -> new ar.edu.utn.frc.tup.piv.llm.application.model.ChallengeCalibrationDraft
                .SkillOverlayEntry(
                    skill.skillVersionId(), skill.action(), skill.replacesSkillVersionId()))
            .toList(),
        request.dimensions() == null ? null : request.dimensions().stream()
            .map(dimension -> new ar.edu.utn.frc.tup.piv.llm.application.model.ChallengeCalibrationDraft
                .DimensionOverride(dimension.key(), dimension.weight()))
            .toList(),
        request.goldenSetVersionId());
    return ResponseEntity.ok(challenges.update(courseCohorteId, challengeId, draft, actor));
  }

  /** Rebases a challenge draft.
   * @param courseCohorteId course partition
   * @param challengeId challenge identifier
   * @param request rebase input
   * @return rebased overlay */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.calibration.write",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping("/challenge-calibrations/{challengeId}/rebase")
  public ResponseEntity<?> rebase(@PathVariable UUID courseCohorteId, @PathVariable UUID challengeId,
      @RequestBody RebaseRequest request) {
    var actor = authorizeMutation(courseCohorteId);
    return ResponseEntity.ok(rebaseService.rebase(courseCohorteId, challengeId,
        request.baselineRunId(), request.expectedRevision(), actor));
  }

  /** Reads review state.
   * @param courseCohorteId course partition
   * @param challengeId challenge identifier
   * @return review state */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.calibrations.read",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @GetMapping("/challenge-calibrations/{challengeId}/reviews")
  public ResponseEntity<?> review(@PathVariable UUID courseCohorteId, @PathVariable UUID challengeId) {
    authorize(courseCohorteId);
    return ResponseEntity.ok(hierarchy.overlay(courseCohorteId, challengeId));
  }

  /** Reads safe metrics.
   * @param courseCohorteId course partition
   * @param runId calibration run
   * @return metrics response */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.calibrations.read",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @GetMapping("/calibrations/{runId}/metrics")
  public CalibrationMetricsResponse metrics(@PathVariable UUID courseCohorteId,
      @PathVariable UUID runId) {
    authorize(courseCohorteId);
    var domainMetrics = metricsService.find(courseCohorteId, runId);
    var metricItems = domainMetrics.stream()
        .map(m -> new CalibrationMetricsResponse.MetricItem(
            m.runId(),
            m.caseId(),
            m.subcriterionId(),
            m.humanScore(),
            m.modelScore(),
            m.absoluteError(),
            m.threshold(),
            null,
            null))
        .toList();
    var dimensionItems = metricsService.findDimensions(courseCohorteId, runId).stream()
        .map(m -> new CalibrationMetricsResponse.MetricItem(
            m.runId(),
            m.caseId(),
            null,
            m.humanScore(),
            m.modelScore(),
            m.absoluteError(),
            m.threshold(),
            m.dimension(),
            m.unstable()))
        .toList();
    return new CalibrationMetricsResponse(
        runId, java.util.stream.Stream.concat(metricItems.stream(), dimensionItems.stream()).toList());
  }

  private CallerIdentity authorize(UUID courseId) {
    CallerIdentity actor = identity.requirePermittedUser();
    courses.requireCourseTeacher(courseId, actor);
    return actor;
  }

  private CallerIdentity authorizeMutation(UUID courseId) {
    CallerIdentity actor = identity.requirePermittedUser();
    courses.requireCourseMutation(courseId, actor);
    return actor;
  }
}
