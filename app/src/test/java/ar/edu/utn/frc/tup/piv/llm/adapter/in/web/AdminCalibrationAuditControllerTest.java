package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.calibration.CalibrationBudgetService;
import ar.edu.utn.frc.tup.piv.llm.application.calibration.CalibrationDraftService;
import ar.edu.utn.frc.tup.piv.llm.application.calibration.CalibrationResourceAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationAuditPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationAuditPort.AuditEvent;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationAuditPort.AuditMetadata;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationAuditPort.AuditPage;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationAuditPort.AuditQuery;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationLimitPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;

class AdminCalibrationAuditControllerTest {

  private CalibrationResourceAuthorization authorization;
  private CalibrationAuditPort audit;
  private CalibrationDraftService drafts;
  private CalibrationBudgetService budget;

  private AdminCalibrationAuditController controller;

  private final UUID draftId = UUID.randomUUID();
  private final UUID courseId = UUID.randomUUID();
  private final UUID adminUserId = UUID.randomUUID();

  @BeforeEach
  void setUp() {
    authorization = mock(CalibrationResourceAuthorization.class);
    audit = mock(CalibrationAuditPort.class);
    drafts = mock(CalibrationDraftService.class);
    budget = mock(CalibrationBudgetService.class);

    controller = new AdminCalibrationAuditController(authorization, audit, drafts, budget);

    var auth = UsernamePasswordAuthenticationToken.authenticated(
        adminUserId.toString(), null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
    auth.setDetails(new GatewayCallerDetails(adminUserId.toString(), "req-1", "trace-1", Set.of("ADMIN")));
    SecurityContextHolder.getContext().setAuthentication(auth);
  }

  @AfterEach
  void tearDown() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void list_success_withMandatoryReasonAndPaging() {
    UUID eventId = UUID.randomUUID();
    Instant occurredAt = Instant.parse("2026-10-08T00:00:00Z");
    AuditEvent event = new AuditEvent(eventId,
        new AuditMetadata(
            new CalibrationAuditPort.AuditScope(courseId, null, null),
            new CalibrationAuditPort.AuditActor(adminUserId, "ADMIN"),
            new CalibrationAuditPort.AuditAction("DRAFT_READ", "compliance review"),
            new CalibrationAuditPort.AuditCorrelation("req-audit", "trace-audit"),
            new CalibrationAuditPort.AuditEvidence(
                new CalibrationAuditPort.AuditIntegrity(CalibrationAuditPort.MIN_EVENT_VERSION, null),
                Map.of("draft_id", draftId.toString()), occurredAt)));
    AuditPage page = new AuditPage(List.of(event), 0, 20, 1);
    when(audit.findAll(any(AuditQuery.class))).thenReturn(page);

    AdminCalibrationAuditController.AuditQueryParams query =
        new AdminCalibrationAuditController.AuditQueryParams(null, null, "ACTION", 0, 20);

    var response = controller.list("Compliance audit", query, "req-1", "trace-1");

    assertThat(response.page()).isEqualTo(0);
    assertThat(response.size()).isEqualTo(20);
    assertThat(response.totalElements()).isEqualTo(1);
    assertThat(response.items()).singleElement().satisfies(item -> {
      assertThat(item.eventId()).isEqualTo(eventId);
      assertThat(item.courseId()).isEqualTo(courseId);
      assertThat(item.actorId()).isEqualTo(adminUserId);
      assertThat(item.action()).isEqualTo("DRAFT_READ");
      assertThat(item.requestId()).isEqualTo("req-audit");
      assertThat(item.details()).containsEntry("draft_id", draftId.toString());
      assertThat(item.occurredAt()).isEqualTo(occurredAt);
    });
    verify(authorization).requireAdmin(any(CallerIdentity.class));
    verify(audit).findAll(any(AuditQuery.class));
  }

  @Test
  void servicePrincipalCannotUseDelegatedAdminUserForAudit() {
    var service = UsernamePasswordAuthenticationToken.authenticated(
        "calibration-service", null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
    service.setDetails(new GatewayCallerDetails(adminUserId.toString(), "req-1", "trace-1", Set.of("ADMIN")));
    SecurityContextHolder.getContext().setAuthentication(service);

    assertThatThrownBy(() -> controller.list("Compliance audit",
        new AdminCalibrationAuditController.AuditQueryParams(null, null, null, 0, 20),
        "req-1", "trace-1"))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException.class);
    verifyNoInteractions(audit);
  }

  @Test
  void list_missingReason_throws400() {
    AdminCalibrationAuditController.AuditQueryParams query =
        new AdminCalibrationAuditController.AuditQueryParams(null, null, null, 0, 20);

    assertThatThrownBy(() -> controller.list("", query, "req-1", "trace-1"))
        .isInstanceOf(CodedException.class)
        .hasMessageContaining("ADMIN_REASON_REQUIRED");
    assertThatThrownBy(() -> controller.list("", query, "req-1", "trace-1"))
        .isInstanceOfSatisfying(
            CodedException.class,
            e -> {
              assertThat(e.code()).isEqualTo("VALIDATION_ERROR");
              assertThat(e.errors()).singleElement().satisfies(error ->
                  assertThat(error).containsEntry("field", "reason"));
            });

    assertThatThrownBy(() -> controller.list(null, query, "req-1", "trace-1"))
        .isInstanceOf(CodedException.class)
        .hasMessageContaining("ADMIN_REASON_REQUIRED");
  }

  @Test
  void list_invertedTimeRange_isAnUnprocessableValidationErrorWithoutQueryingTheAudit() {
    var inverted = new AdminCalibrationAuditController.AuditQueryParams(
        Instant.parse("2026-10-09T00:00:00Z"), Instant.parse("2026-10-08T00:00:00Z"), null, 0, 20);

    assertThatThrownBy(() -> controller.list("Compliance audit", inverted, "req-1", "trace-1"))
        .isInstanceOfSatisfying(CodedException.class, failure -> {
          assertThat(failure.code()).isEqualTo("VALIDATION_ERROR");
          assertThat(failure.httpStatus()).isEqualTo(422);
          assertThat(failure.errors()).singleElement()
              .satisfies(error -> assertThat(error).containsEntry("field", "to"));
        });
    verifyNoInteractions(audit);
  }

  @Test
  void list_invalidPagingOrMissingRequestId_throws400() {
    AdminCalibrationAuditController.AuditQueryParams queryNegPage =
        new AdminCalibrationAuditController.AuditQueryParams(null, null, null, -1, 20);
    assertThatThrownBy(() -> controller.list("reason", queryNegPage, "req-1", "trace-1"))
        .isInstanceOf(CodedException.class)
        .hasMessageContaining("DRAFT_REQUEST_INVALID");

    AdminCalibrationAuditController.AuditQueryParams queryZeroSize =
        new AdminCalibrationAuditController.AuditQueryParams(null, null, null, 0, 0);
    assertThatThrownBy(() -> controller.list("reason", queryZeroSize, "req-1", "trace-1"))
        .isInstanceOf(CodedException.class)
        .hasMessageContaining("DRAFT_REQUEST_INVALID");

    AdminCalibrationAuditController.AuditQueryParams queryHugeSize =
        new AdminCalibrationAuditController.AuditQueryParams(null, null, null, 0, 101);
    assertThatThrownBy(() -> controller.list("reason", queryHugeSize, "req-1", "trace-1"))
        .isInstanceOf(CodedException.class)
        .hasMessageContaining("DRAFT_REQUEST_INVALID");

    AdminCalibrationAuditController.AuditQueryParams validQuery =
        new AdminCalibrationAuditController.AuditQueryParams(null, null, null, 0, 20);
    assertThatThrownBy(() -> controller.list("reason", validQuery, "", "trace-1"))
        .isInstanceOf(CodedException.class)
        .hasMessageContaining("DRAFT_REQUEST_INVALID");
  }

  @Test
  void listDrafts_success_delegatesToDraftsService() {
    CalibrationDraftService.AdminDraftPage page =
        new CalibrationDraftService.AdminDraftPage(List.of(), 0, 20, 0);
    when(drafts.listAdmin(eq(0), eq(20), eq("Review reason"), any())).thenReturn(page);

    var response = controller.listDrafts("Review reason", 0, 20, "req-1", "trace-1");

    assertThat(response.page()).isEqualTo(0);
    assertThat(response.size()).isEqualTo(20);
    verify(drafts).listAdmin(eq(0), eq(20), eq("Review reason"), any());
  }

  @Test
  void listDrafts_missingRequestId_throws400() {
    assertThatThrownBy(() -> controller.listDrafts("reason", 0, 20, "", "trace-1"))
        .isInstanceOf(CodedException.class)
        .hasMessageContaining("DRAFT_REQUEST_INVALID");
  }

  @Test
  void listDrafts_invalidDelegatedIdentity_returns403() {
    var auth = UsernamePasswordAuthenticationToken.authenticated(
        "admin-service", null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
    auth.setDetails(new GatewayCallerDetails("not-a-uuid", "req-1", "trace-1", Set.of("ADMIN")));
    SecurityContextHolder.getContext().setAuthentication(auth);

    assertThatThrownBy(() -> controller.listDrafts("reason", 0, 20, "req-1", "trace-1"))
        .isInstanceOf(CodedException.class)
        .satisfies(ex -> assertThat(LlmErrorCode.statusOf((CodedException) ex))
            .isEqualTo(org.springframework.http.HttpStatus.FORBIDDEN));
  }

  @Test
  void getDraft_success_delegatesToDraftsService() {
    Instant now = Instant.now();
    CalibrationDraftService.AdminDraft draft = new CalibrationDraftService.AdminDraft(
        draftId, courseId, null, "COURSE", 1L, "DRAFT", now, now);
    when(drafts.getAdmin(eq(draftId), eq("Inspection reason"), any())).thenReturn(draft);

    var response = controller.getDraft(draftId, "Inspection reason", "req-1", "trace-1");

    assertThat(response.draftId()).isEqualTo(draftId);
    assertThat(response.revision()).isEqualTo(1L);
    verify(drafts).getAdmin(eq(draftId), eq("Inspection reason"), any());
  }

  @Test
  void updateLimits_success_authorizesAndSavesPolicy() {
    Instant now = Instant.now();
    var limitsReq = new AdminCalibrationAuditController.LimitsRequest(5, 5000L, 4096L, 10, 60);
    var body = new AdminCalibrationAuditController.LimitUpdateRequest(limitsReq, now);

    var savedPolicy = new CalibrationLimitPolicyPort.LimitPolicy(
        UUID.randomUUID(), null, limitsReq.toPort(), now, null);
    when(budget.savePolicy(eq(null), any(), eq("Update policy"), any())).thenReturn(savedPolicy);

    var response = controller.updateLimits("Update policy", body, "req-1", "trace-1");

    assertThat(response.limits().maxSkillCount()).isEqualTo(5);
    assertThat(response.limits().maxContextTokens()).isEqualTo(4096L);
    verify(authorization).requireAdmin(any());
    verify(budget).savePolicy(eq(null), any(), eq("Update policy"), any());
  }
}
