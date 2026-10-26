package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.SkillIncidentReprocessRequest;
import ar.edu.utn.frc.tup.piv.llm.application.port.in.ReprocessSkillIncidentUseCase;
import ar.edu.utn.frc.tup.piv.llm.application.port.in.ReprocessSkillIncidentUseCase.ReprocessSkillIncidentCommand;
import ar.edu.utn.frc.tup.piv.llm.application.port.in.ReprocessSkillIncidentUseCase.ReprocessingResult;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.ReprocessingStatus;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;

class SkillIncidentReprocessingControllerTest {
  private final UUID adminId = UUID.randomUUID();
  private final UUID incidentId = UUID.randomUUID();
  private final UUID originSkillVersionId = UUID.randomUUID();
  private final UUID targetAttemptId = UUID.randomUUID();
  private ReprocessSkillIncidentUseCase useCase;
  private SkillIncidentReprocessingController controller;

  @BeforeEach
  void setUp() {
    useCase = mock(ReprocessSkillIncidentUseCase.class);
    controller = new SkillIncidentReprocessingController(useCase);
    var auth = UsernamePasswordAuthenticationToken.authenticated(
        adminId.toString(), null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
    auth.setDetails(new GatewayCallerDetails(adminId.toString(), "request-1", "trace-1", Set.of("ADMIN")));
    SecurityContextHolder.getContext().setAuthentication(auth);
  }

  @AfterEach
  void tearDown() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void reprocessForwardsTraceAndReturnsRunStatus() {
    UUID runId = UUID.randomUUID();
    UUID targetSkillVersionId = UUID.randomUUID();
    String traceparent = "00-0123456789abcdef0123456789abcdef-0123456789abcdef-01";
    when(useCase.reprocess(any(ReprocessSkillIncidentCommand.class)))
        .thenReturn(new ReprocessingResult(
            runId, "key-1", ReprocessingStatus.AWAITING_ORIGIN_RESEND, true));

    var response = controller.reprocess(
        incidentId,
        "key-1",
        "request-1",
        traceparent,
        new SkillIncidentReprocessRequest(
            originSkillVersionId, targetSkillVersionId, targetAttemptId, "revisar skill"));

    assertThat(response.reprocessingRunId()).isEqualTo(runId);
    assertThat(response.status()).isEqualTo(ReprocessingStatus.AWAITING_ORIGIN_RESEND);

    ArgumentCaptor<ReprocessSkillIncidentCommand> captor =
        ArgumentCaptor.forClass(ReprocessSkillIncidentCommand.class);
    verify(useCase).reprocess(captor.capture());
    ReprocessSkillIncidentCommand command = captor.getValue();
    assertThat(command.incidentId()).isEqualTo(incidentId);
    assertThat(command.originSkillVersionId()).isEqualTo(originSkillVersionId);
    assertThat(command.targetSkillVersionId()).isEqualTo(targetSkillVersionId);
    assertThat(command.targetAttemptId()).isEqualTo(targetAttemptId);
    assertThat(command.reason()).isEqualTo("revisar skill");
    assertThat(command.idempotencyKey()).isEqualTo("key-1");
    assertThat(command.requestId()).isEqualTo("request-1");
    assertThat(command.traceparent()).isEqualTo(traceparent);
  }

  @Test
  void reprocessRejectsNonAdminHuman() {
    var auth = UsernamePasswordAuthenticationToken.authenticated(
        adminId.toString(), null, List.of(new SimpleGrantedAuthority("ROLE_PROFESSOR")));
    auth.setDetails(new GatewayCallerDetails(
        adminId.toString(), "request-1", "trace-1", Set.of("PROFESSOR")));
    SecurityContextHolder.getContext().setAuthentication(auth);

    assertThatThrownBy(() -> controller.reprocess(
        incidentId, "key-1", "request-1", "trace-1",
        new SkillIncidentReprocessRequest(originSkillVersionId, null, targetAttemptId, "reason")))
        .isInstanceOfSatisfying(
            CodedException.class,
            e -> assertThat(LlmErrorCode.statusOf(e).value()).isEqualTo(403));
  }

  @Test
  void reprocessRejectsMissingHumanPrincipal() {
    SecurityContextHolder.clearContext();

    assertThatThrownBy(() -> controller.reprocess(
        incidentId, "key-1", "request-1", "trace-1",
        new SkillIncidentReprocessRequest(originSkillVersionId, null, targetAttemptId, "reason")))
        .isInstanceOfSatisfying(
            CodedException.class,
            e -> assertThat(LlmErrorCode.statusOf(e).value()).isEqualTo(401));
  }

  @Test
  void reprocessRejectsInvalidCorrelationHeaders() {
    assertThatThrownBy(() -> controller.reprocess(
        incidentId, "key-1", " ", "trace-1",
        new SkillIncidentReprocessRequest(originSkillVersionId, null, targetAttemptId, "reason")))
        .isInstanceOfSatisfying(
            CodedException.class,
            exception -> assertThat(LlmErrorCode.statusOf(exception)).isEqualTo(HttpStatus.BAD_REQUEST));

    assertThatThrownBy(() -> controller.reprocess(
        incidentId, " ", "request-1", "trace-1",
        new SkillIncidentReprocessRequest(originSkillVersionId, null, targetAttemptId, "reason")))
        .isInstanceOfSatisfying(
            CodedException.class,
            exception -> assertThat(LlmErrorCode.statusOf(exception)).isEqualTo(HttpStatus.BAD_REQUEST));
  }

  @Test
  void reprocessRejectsHeadersLongerThanTheirColumn() {
    String longKey = "k".repeat(256);
    String longRequestId = "r".repeat(201);
    String longTraceparent = "t".repeat(256);

    assertThatThrownBy(() -> controller.reprocess(
        incidentId, longKey, "request-1", "trace-1",
        new SkillIncidentReprocessRequest(originSkillVersionId, null, targetAttemptId, "reason")))
        .isInstanceOfSatisfying(
            CodedException.class,
            exception -> assertThat(LlmErrorCode.statusOf(exception)).isEqualTo(HttpStatus.BAD_REQUEST));

    assertThatThrownBy(() -> controller.reprocess(
        incidentId, "key-1", longRequestId, "trace-1",
        new SkillIncidentReprocessRequest(originSkillVersionId, null, targetAttemptId, "reason")))
        .isInstanceOfSatisfying(
            CodedException.class,
            exception -> assertThat(LlmErrorCode.statusOf(exception)).isEqualTo(HttpStatus.BAD_REQUEST));

    assertThatThrownBy(() -> controller.reprocess(
        incidentId, "key-1", "request-1", longTraceparent,
        new SkillIncidentReprocessRequest(originSkillVersionId, null, targetAttemptId, "reason")))
        .isInstanceOfSatisfying(
            CodedException.class,
            exception -> assertThat(LlmErrorCode.statusOf(exception)).isEqualTo(HttpStatus.BAD_REQUEST));

    verify(useCase, org.mockito.Mockito.never())
        .reprocess(any(ReprocessSkillIncidentCommand.class));
  }

  @Test
  void reprocessAllowsOmittedTargetSkillVersion() {
    UUID runId = UUID.randomUUID();
    when(useCase.reprocess(any(ReprocessSkillIncidentCommand.class)))
        .thenReturn(new ReprocessingResult(runId, "key-1", ReprocessingStatus.COMPLETED, true));

    var response = controller.reprocess(
        incidentId, "key-1", "request-1", "trace-1",
        new SkillIncidentReprocessRequest(originSkillVersionId, null, targetAttemptId, "reason"));

    assertThat(response.reprocessingRunId()).isEqualTo(runId);
    assertThat(response.status()).isEqualTo(ReprocessingStatus.COMPLETED);
  }
}
