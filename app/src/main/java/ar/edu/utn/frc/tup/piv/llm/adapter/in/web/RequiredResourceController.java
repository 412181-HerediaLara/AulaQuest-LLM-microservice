package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.RequiredResourceDtos;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GatewayIdentitySupport;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import ar.edu.utn.frc.tup.piv.llm.application.requiredresource.GetCalibrationStatusUseCase;
import ar.edu.utn.frc.tup.piv.llm.application.requiredresource.ListRequiredResourcesUseCase;
import ar.edu.utn.frc.tup.piv.llm.application.requiredresource.SynchronizeRequiredResourceSnapshotUseCase;
import ar.edu.utn.frc.tup.piv.llm.domain.requiredresource.RequiredResource;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Course-scoped read API and Courses-service synchronization endpoint. */
@RestController
public class RequiredResourceController {
  /** Scope that identifies the Courses registry writer. */
  private static final String REGISTRY_SCOPE = "llm:required-resources:write";
  /** Lists the active registered projection. */
  private final ListRequiredResourcesUseCase list;
  /** Reads registration and calibration status. */
  private final GetCalibrationStatusUseCase status;
  /** Applies the Courses snapshot. */
  private final SynchronizeRequiredResourceSnapshotUseCase synchronize;
  /** Resolves the authenticated caller. */
  private final GoldenSetAuthorization identity;
  /** Verifies active teacher membership of the course. */
  private final CourseAuthorization courses;
  /** Trusted Courses service allowed to read registration status. */
  private final String trustedCoursesService;

  /** @param listParam list use case
   * @param statusParam status use case
   * @param syncParam sync use case
   * @param identityParam caller identity resolver
   * @param coursesParam course membership authorization
   * @param trustedCoursesServiceParam Courses identity allowed to read status */
  public RequiredResourceController(
      ListRequiredResourcesUseCase listParam,
      GetCalibrationStatusUseCase statusParam,
      SynchronizeRequiredResourceSnapshotUseCase syncParam,
      GoldenSetAuthorization identityParam,
      CourseAuthorization coursesParam,
      @Value("${llm.required-resources.trusted-service:course-service}")
          String trustedCoursesServiceParam) {
    this.list = listParam;
    this.status = statusParam;
    this.synchronize = syncParam;
    this.identity = identityParam;
    this.courses = coursesParam;
    this.trustedCoursesService = trustedCoursesServiceParam;
  }

  /** Lists registered active resources of a course grouped by kind.
   * @param courseId course cohort id
   * @param calibration calibration filter
   * @return grouped registered resources */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.rag.read", legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {REGISTRY_SCOPE})
  @GetMapping("${app.api.private-path}/courses/{courseId}/required-resources")
  public RequiredResourceDtos.CourseResourcesResponse resources(
      @PathVariable UUID courseId,
      @RequestParam(defaultValue = "ANY") ListRequiredResourcesUseCase.Filter calibration) {
    authorize(courseId);
    var result = list.execute(courseId, calibration);
    return new RequiredResourceDtos.CourseResourcesResponse(result.courseCohortId(),
        result.courses().stream().map(row -> new RequiredResourceDtos.ResourceResponse(
            row.resourceId(), row.calibrationState())).toList(),
        result.challenges().stream().map(row -> new RequiredResourceDtos.ResourceResponse(
            row.resourceId(), row.calibrationState())).toList());
  }

  /** Reads the course registration status.
   * @param courseId course cohort id
   * @return read-only status */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.rag.read", legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {REGISTRY_SCOPE})
  @GetMapping("${app.api.private-path}/courses/{courseId}/calibration-status")
  public RequiredResourceDtos.StatusResponse courseStatus(@PathVariable UUID courseId) {
    authorize(courseId);
    return toResponse(status.course(courseId));
  }

  /** Reads the challenge registration status.
   * @param courseId course cohort id
   * @param challengeId challenge id
   * @return read-only status */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.rag.read", legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {REGISTRY_SCOPE})
  @GetMapping(
      "${app.api.private-path}/courses/{courseId}/challenges/{challengeId}/calibration-status")
  public RequiredResourceDtos.StatusResponse challengeStatus(
      @PathVariable UUID courseId,
      @PathVariable UUID challengeId) {
    authorize(courseId);
    return toResponse(status.execute(RequiredResource.ResourceType.CHALLENGE, challengeId, courseId));
  }

  /** Allows the trusted Courses service (with the registry scope) or an active
   * teacher of the course; any other caller is rejected.
   * @param courseId course cohort id */
  private void authorize(UUID courseId) {
    if (isTrustedCoursesService()) {
      return;
    }
    courses.requireCourseTeacher(courseId, identity.requirePermittedUser());
  }

  private boolean isTrustedCoursesService() {
    Authentication auth = SecurityContextHolder.getContext().getAuthentication();
    return auth != null
        && trustedCoursesService.equals(auth.getName())
        && GatewayIdentitySupport.hasAuthority(auth, REGISTRY_SCOPE);
  }

  private static RequiredResourceDtos.StatusResponse toResponse(GetCalibrationStatusUseCase.Status result) {
    return new RequiredResourceDtos.StatusResponse(
        result.registered(), result.calibrationState(), result.effectiveCalibrationId());
  }

  /** Applies an idempotent, upsert-only Courses snapshot. Mandatory
   * correlation: a missing or blank header yields 400 before persistence.
   * @param request snapshot payload
   * @param requestId request correlation id
   * @param traceparent W3C trace context
   * @return applied item count */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.rag.write",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {REGISTRY_SCOPE})
  @PostMapping("${app.api.private-path}/internal/required-resources/sync")
  @PreAuthorize("hasAuthority('llm:required-resources:write')")
  public ResponseEntity<Integer> sync(
      @Valid @RequestBody RequiredResourceDtos.SyncRequest request,
      @RequestHeader(value = "X-Request-Id", required = false) String requestId,
      @RequestHeader(value = "traceparent", required = false) String traceparent) {
    requireCorrelation(requestId, traceparent);
    var items = request.items().stream()
        .map(item -> new SynchronizeRequiredResourceSnapshotUseCase.SyncItem(
            item.resourceType(), item.resourceId(), item.courseCohortId(), item.sourceActive(),
            item.requiresCalibration(), item.sourceVersion()))
        .toList();
    var command = new SynchronizeRequiredResourceSnapshotUseCase.SyncCommand(
        request.syncBatchId(), request.snapshotVersion(), items, requestId, traceparent);
    return ResponseEntity.ok(synchronize.execute(command));
  }

  /** Fails fast when either mandatory platform correlation header is absent or
   * blank, so no use case or repository is ever invoked with null correlation.
   * @param requestId request correlation id
   * @param traceparent W3C trace context
   */
  private static void requireCorrelation(String requestId, String traceparent) {
    if (requestId == null || requestId.isBlank()) {
      throw new MissingCorrelationHeaderException("X-Request-Id");
    }
    if (traceparent == null || traceparent.isBlank()) {
      throw new MissingCorrelationHeaderException("traceparent");
    }
  }

  /** Mandatory platform correlation header absent or blank. */
  public static class MissingCorrelationHeaderException extends RuntimeException {
    /** Serialization identity. */
    private static final long serialVersionUID = 1L;

    /** @param header name of the absent or blank header */
    public MissingCorrelationHeaderException(String header) {
      super(header);
    }
  }
}
