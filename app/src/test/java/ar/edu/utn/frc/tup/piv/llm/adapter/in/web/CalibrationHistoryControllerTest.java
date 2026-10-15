package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseMembershipFixtures;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillAuthorizationPort;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.calibration.CalibrationBudgetService;
import ar.edu.utn.frc.tup.piv.llm.application.calibration.CalibrationResourceAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationAuditPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationAuditPort.AuditPage;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationAuditPort.AuditQuery;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftPort.CalibrationRunSummary;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationLimitPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunHistoryPort;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class CalibrationHistoryControllerTest {

  private CalibrationResourceAuthorization authorization;
  private CalibrationRunHistoryPort runs;
  private CalibrationBudgetService budget;
  private CalibrationAuditPort audit;

  private CalibrationHistoryController controller;

  private final UUID courseId = UUID.randomUUID();
  private final UUID runId = UUID.randomUUID();

  @BeforeEach
  void setUp() {
    authorization = mock(CalibrationResourceAuthorization.class);
    runs = mock(CalibrationRunHistoryPort.class);
    budget = mock(CalibrationBudgetService.class);
    audit = mock(CalibrationAuditPort.class);

    controller = new CalibrationHistoryController(authorization, runs, budget, audit);
    HumanPrincipalTestSupport.asHumanUser(UUID.randomUUID(), "PROFESSOR");
  }

  @AfterEach
  void tearDown() {
    HumanPrincipalTestSupport.clear();
  }

  private CalibrationRunSummary createSummary(UUID id, String state) {
    Instant now = Instant.now();
    return new CalibrationRunSummary(
        id, state, "COURSE", UUID.randomUUID(), UUID.randomUUID(), 100,
        BigDecimal.valueOf(0.12), 1, null, now, now);
  }

  @Test
  void list_success_authorizesTeacherAndPagesHistory() {
    CalibrationRunSummary item = createSummary(runId, "PASSED");
    when(runs.findByCourse(courseId, 20, 0)).thenReturn(List.of(item));
    when(runs.countByCourse(courseId)).thenReturn(1L);

    var response = controller.list(courseId, 0, 20, "req-1", "trace-1");

    assertThat(response.items()).hasSize(1);
    assertThat(response.items().get(0).identity().id()).isEqualTo(runId);
    assertThat(response.page()).isEqualTo(0);
    assertThat(response.size()).isEqualTo(20);
    assertThat(response.totalElements()).isEqualTo(1);
    verify(authorization).requireCourseTeacher(eq(courseId), any(CallerIdentity.class));
  }

  @Test
  void list_invalidPaging_throwsBadRequest() {
    assertThatThrownBy(() -> controller.list(courseId, -1, 20, "req-1", "trace-1"))
        .isInstanceOf(ResponseStatusException.class)
        .satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));

    assertThatThrownBy(() -> controller.list(courseId, 0, 0, "req-1", "trace-1"))
        .isInstanceOf(ResponseStatusException.class)
        .satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));

    assertThatThrownBy(() -> controller.list(courseId, 0, 101, "req-1", "trace-1"))
        .isInstanceOf(ResponseStatusException.class)
        .satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
  }

  @Test
  void list_usesLongOffsetForMaximumPageNumber() {
    long expectedOffset = (long) Integer.MAX_VALUE * 20;
    when(runs.findByCourse(courseId, 20, expectedOffset)).thenReturn(List.of());
    when(runs.countByCourse(courseId)).thenReturn(0L);

    var response = controller.list(courseId, Integer.MAX_VALUE, 20, "req-1", "trace-1");

    assertThat(response.items()).isEmpty();
    assertThat(response.totalElements()).isZero();
    verify(runs).findByCourse(courseId, 20, expectedOffset);
  }

  @Test
  void getRun_success() {
    CalibrationRunSummary item = createSummary(runId, "PASSED");
    when(runs.findByCourseAndRun(courseId, runId)).thenReturn(Optional.of(item));

    var response = controller.getRun(courseId, runId, "req-1", "trace-1");

    assertThat(response.id()).isEqualTo(runId);
    assertThat(response.state()).isEqualTo("PASSED");
    verify(authorization).requireCourseTeacher(eq(courseId), any(CallerIdentity.class));
  }

  @Test
  void getRun_notFoundOrStranger_throwsResourceNotFound() {
    when(runs.findByCourseAndRun(courseId, runId)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> controller.getRun(courseId, runId, "req-1", "trace-1"))
        .isInstanceOf(ResourceNotFoundException.class)
        .hasMessage("CALIBRATION_RESOURCE_NOT_FOUND");
  }

  @Test
  void rejectCancellation_alwaysRejectsWith409Conflict() {
    CalibrationRunSummary item = createSummary(runId, "RUNNING");
    when(runs.findByCourseAndRun(courseId, runId)).thenReturn(Optional.of(item));

    assertThatThrownBy(() -> controller.rejectCancellation(courseId, runId, "req-1", "trace-1"))
        .isInstanceOf(ResponseStatusException.class)
        .satisfies(ex -> {
          ResponseStatusException rse = (ResponseStatusException) ex;
          assertThat(rse.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
          assertThat(rse.getReason()).isEqualTo("CALIBRATION_CANCELLATION_UNSUPPORTED");
        });
    verify(authorization).requireCourseMutation(eq(courseId), any(CallerIdentity.class));
  }

  @Test
  void rejectCancellation_runNotFound_throwsResourceNotFound() {
    when(runs.findByCourseAndRun(courseId, runId)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> controller.rejectCancellation(courseId, runId, "req-1", "trace-1"))
        .isInstanceOf(ResourceNotFoundException.class)
        .hasMessage("CALIBRATION_RESOURCE_NOT_FOUND");
  }

  @Test
  void limits_success() {
    Instant now = Instant.now();
    var limitsObj = new CalibrationLimitPolicyPort.Limits(5, 5000L, 4096L, 10, 60);
    var policy = new CalibrationLimitPolicyPort.LimitPolicy(UUID.randomUUID(), courseId, limitsObj, now, null);
    when(budget.findEffectivePolicy(courseId)).thenReturn(Optional.of(policy));

    var response = controller.limits(courseId, "req-1", "trace-1");

    assertThat(response.limits().maxSkillCount()).isEqualTo(5);
    assertThat(response.limits().maxContextTokens()).isEqualTo(4096L);
    verify(authorization).requireCourseTeacher(eq(courseId), any(CallerIdentity.class));
  }

  @Test
  void limits_withoutConfiguredPolicy_returnsDomainConflict() {
    when(budget.findEffectivePolicy(courseId)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> controller.limits(courseId, "req-1", "trace-1"))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.application.exception.CalibrationPolicyNotConfiguredException.class)
        .hasMessage("CALIBRATION_POLICY_NOT_CONFIGURED");
  }

  @Test
  void courseAudit_success_authorizesTeacherAndPagesAudit() {
    AuditPage page = new AuditPage(List.of(), 0, 20, 0);
    when(audit.findByCourse(eq(courseId), any(AuditQuery.class))).thenReturn(page);

    var query = new CalibrationHistoryController.AuditQueryParams(null, null, "ACTION", 0, 20);
    var response = controller.courseAudit(courseId, query, "req-1", "trace-1");

    assertThat(response.page()).isEqualTo(0);
    assertThat(response.size()).isEqualTo(20);
    verify(authorization).requireCourseTeacher(eq(courseId), any(CallerIdentity.class));
    verify(audit).findByCourse(eq(courseId), any(AuditQuery.class));
  }

  @Test
  void rejectCancellation_readOnlyTeacher_isForbiddenBeforeTheRunIsLoaded() {
    var real = new CalibrationResourceAuthorization(
        CourseMembershipFixtures.readOnlyTeacher(),
        mock(CalibrationDraftPort.class),
        mock(SkillAuthorizationPort.class));
    var readOnly = new CalibrationHistoryController(real, runs, budget, audit);

    CourseMembershipFixtures.assertWriteForbidden(
        () -> readOnly.rejectCancellation(courseId, runId, "req-1", "trace-1"));

    verifyNoInteractions(runs);
  }
}
