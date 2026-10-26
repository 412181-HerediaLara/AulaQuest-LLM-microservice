package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.calibration.CalibrationDraftService;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

class AdminCalibrationDraftControllerTest {

  private CalibrationDraftService drafts;

  private AdminCalibrationDraftController controller;

  private final UUID draftId = UUID.randomUUID();
  private final UUID courseId = UUID.randomUUID();
  private final UUID adminUserId = UUID.randomUUID();

  @BeforeEach
  void setUp() {
    drafts = mock(CalibrationDraftService.class);
    controller = new AdminCalibrationDraftController(drafts);

    var auth = UsernamePasswordAuthenticationToken.authenticated(
        adminUserId.toString(), null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
    auth.setDetails(new GatewayCallerDetails(
        adminUserId.toString(), "req-1", "trace-1", Set.of("ADMIN")));
    SecurityContextHolder.getContext().setAuthentication(auth);
  }

  @AfterEach
  void tearDown() {
    SecurityContextHolder.clearContext();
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
  void getDraft_blankRequestId_throws400() {
    assertThatThrownBy(() -> controller.getDraft(draftId, "reason", " ", "trace-1"))
        .isInstanceOf(CodedException.class)
        .hasMessageContaining("DRAFT_REQUEST_INVALID");
    verify(drafts, never()).getAdmin(any(), any(), any());
  }
}
