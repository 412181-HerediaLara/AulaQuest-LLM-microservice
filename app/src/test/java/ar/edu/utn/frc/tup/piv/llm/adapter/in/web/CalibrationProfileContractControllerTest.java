package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseMembershipFixtures;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.CalibrationProfileDtos.ActivationInput;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.CalibrationProfileDtos.CalibrationActivationPreviewResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.CalibrationProfileDtos.OperationResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationActivationPreviewService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationActivationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationLifecycleService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationMigrationConfirmation;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationVerificationIdempotency;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import org.springframework.mock.web.MockHttpServletRequest;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.CalibrationMigrationPreview;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CalibrationProfileContractControllerTest {
  private final CourseAuthorization authorization = mock(CourseAuthorization.class);
  private final CalibrationLifecycleService lifecycle = mock(CalibrationLifecycleService.class);
  private final GoldenSetAuthorization identity = mock(GoldenSetAuthorization.class);
  private final CalibrationActivationPreviewService previews =
      mock(CalibrationActivationPreviewService.class);
  private final CalibrationActivationService activation = mock(CalibrationActivationService.class);
  private final CalibrationMigrationConfirmation confirmations =
      mock(CalibrationMigrationConfirmation.class);
  private final CalibrationVerificationIdempotency idempotency =
      mock(CalibrationVerificationIdempotency.class);
  private final CalibrationProfileContractController controller =
      new CalibrationProfileContractController(authorization, lifecycle, identity, new CalibrationProfileContractController.CalibrationWorkflowDependencies(
              previews, activation, confirmations, idempotency));

  @Test
  void activationPreviewPersistsTheExpiringReceiptForReplay() {
    UUID course = UUID.randomUUID();
    UUID runId = UUID.randomUUID();
    UUID key = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    var actor = actor();
    when(identity.requirePermittedUser()).thenReturn(actor);
    when(identity.requirePermittedUser()).thenReturn(actor);
    Instant expiry = Instant.now().plusSeconds(600);
    var preview = new CalibrationMigrationPreview(List.of(challenge), List.of());
    when(idempotency.replay(eq("calibration_profile.activation_preview"), eq(actor), eq(key),
        org.mockito.ArgumentMatchers.anyString())).thenReturn(Optional.empty());
    when(previews.preview(course, runId)).thenReturn(preview);
    when(confirmations.issue(course, runId, java.util.Set.of(challenge))).thenReturn("token");
    when(confirmations.expiresAt("token")).thenReturn(Optional.of(expiry));

    var response = controller.activationPreview(course, runId, request(key));

    assertThat(response.getStatusCode().value()).isEqualTo(201);
    assertThat(response.getBody().expiresAt()).isEqualTo(expiry);
    verify(idempotency).complete(eq("calibration_profile.activation_preview"), eq(actor),
        eq(key), eq(runId), any(CalibrationActivationPreviewResponse.class));
  }

  @Test
  void activationPreviewReleasesIdempotencyAndRethrowsOnFailure() {
    UUID course = UUID.randomUUID();
    UUID runId = UUID.randomUUID();
    UUID key = UUID.randomUUID();
    var actor = actor();
    when(identity.requirePermittedUser()).thenReturn(actor);
    when(identity.requirePermittedUser()).thenReturn(actor);
    when(idempotency.replay(eq("calibration_profile.activation_preview"), eq(actor), eq(key),
        org.mockito.ArgumentMatchers.anyString())).thenReturn(Optional.empty());
    RuntimeException failure = new IllegalStateException("preview-not-available");
    when(previews.preview(course, runId)).thenThrow(failure);

    assertThatThrownBy(() -> controller.activationPreview(course, runId, request(key)))
        .isSameAs(failure);

    verify(idempotency).release("calibration_profile.activation_preview", actor, key);
    verify(idempotency, never()).complete(any(), any(), any(), any(), any());
  }

  @Test
  void activationPreviewReplaysExistingReceiptWithoutRecomputing() {
    UUID course = UUID.randomUUID();
    UUID runId = UUID.randomUUID();
    UUID key = UUID.randomUUID();
    var actor = actor();
    when(identity.requirePermittedUser()).thenReturn(actor);
    when(identity.requirePermittedUser()).thenReturn(actor);
    var cached = new CalibrationActivationPreviewResponse(
        runId, "token", Instant.now(), Instant.now().plusSeconds(600), List.of(), List.of());
    when(idempotency.replay(eq("calibration_profile.activation_preview"), eq(actor), eq(key),
        org.mockito.ArgumentMatchers.anyString())).thenReturn(Optional.of((JsonNode) JsonNodeFactory.instance.objectNode()));
    when(idempotency.convert(any(), eq(CalibrationActivationPreviewResponse.class)))
        .thenReturn(cached);

    var response = controller.activationPreview(course, runId, request(key));

    assertThat(response.getStatusCode().value()).isEqualTo(201);
    assertThat(response.getBody()).isEqualTo(cached);
    verifyNoInteractions(previews);
  }

  @Test
  void activatePersistsReceiptAndMigratesSelectedChallenges() {
    UUID course = UUID.randomUUID();
    UUID runId = UUID.randomUUID();
    UUID key = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    var actor = actor();
    when(identity.requirePermittedUser()).thenReturn(actor);
    when(identity.requirePermittedUser()).thenReturn(actor);
    var input = new ActivationInput(runId, "preview-token", Set.of(challenge));
    when(idempotency.replay(eq("calibration_profile.activate"), eq(actor), eq(key),
        org.mockito.ArgumentMatchers.anyString())).thenReturn(Optional.empty());

    var response = controller.activate(course, input, request(key));

    assertThat(response.getStatusCode().value()).isEqualTo(201);
    assertThat(response.getBody().state()).isEqualTo("ACTIVE");
    verify(authorization).requireCourseMutation(course, actor);
    verify(activation).activateAndMigrate(course, runId, actor, "preview-token", Set.of(challenge));
    verify(idempotency).complete(eq("calibration_profile.activate"), eq(actor), eq(key), eq(runId),
        any(OperationResponse.class));
  }

  @Test
  void activateRejectsReadOnlyProfessor() {
    UUID course = UUID.randomUUID();
    UUID runId = UUID.randomUUID();
    UUID key = UUID.randomUUID();
    var actor = actor();
    when(identity.requirePermittedUser()).thenReturn(actor);
    when(identity.requirePermittedUser()).thenReturn(actor);
    var input = new ActivationInput(runId, "preview-token", Set.of());
    doThrow(LlmErrorCode.FORBIDDEN.exception("El actor no tiene permisos de escritura en este curso"))
        .when(authorization).requireCourseMutation(course, actor);

    assertThatThrownBy(() -> controller.activate(course, input, request(key)))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException.class)
        .hasMessageContaining("El actor no tiene permisos de escritura en este curso");
  }

  @Test
  void activateReplaysExistingReceiptWithoutRecomputing() {
    UUID course = UUID.randomUUID();
    UUID runId = UUID.randomUUID();
    UUID key = UUID.randomUUID();
    var actor = actor();
    when(identity.requirePermittedUser()).thenReturn(actor);
    when(identity.requirePermittedUser()).thenReturn(actor);
    var input = new ActivationInput(runId, "preview-token", Set.of());
    var cached = new OperationResponse(runId, "ACTIVE", Instant.now(), List.of(), List.of());
    when(idempotency.replay(eq("calibration_profile.activate"), eq(actor), eq(key),
        org.mockito.ArgumentMatchers.anyString())).thenReturn(Optional.of((JsonNode) JsonNodeFactory.instance.objectNode()));
    when(idempotency.convert(any(), eq(OperationResponse.class))).thenReturn(cached);

    var response = controller.activate(course, input, request(key));

    assertThat(response.getStatusCode().value()).isEqualTo(201);
    assertThat(response.getBody()).isEqualTo(cached);
    verifyNoInteractions(activation);
  }

  @Test
  void activateReleasesIdempotencyAndRethrowsOnFailure() {
    UUID course = UUID.randomUUID();
    UUID runId = UUID.randomUUID();
    UUID key = UUID.randomUUID();
    var actor = actor();
    when(identity.requirePermittedUser()).thenReturn(actor);
    when(identity.requirePermittedUser()).thenReturn(actor);
    var input = new ActivationInput(runId, "preview-token", Set.of());
    when(idempotency.replay(eq("calibration_profile.activate"), eq(actor), eq(key),
        org.mockito.ArgumentMatchers.anyString())).thenReturn(Optional.empty());
    RuntimeException failure = new IllegalStateException("activation-conflict");
    doThrow(failure).when(activation)
        .activateAndMigrate(course, runId, actor, "preview-token", Set.of());

    assertThatThrownBy(() -> controller.activate(course, input, request(key)))
        .isSameAs(failure);

    verify(idempotency).release("calibration_profile.activate", actor, key);
    verify(idempotency, never()).complete(any(), any(), any(), any(), any());
  }

  @Test
  void activationPreviewRejectsMissingIdempotencyKeyHeader() {
    UUID course = UUID.randomUUID();
    UUID runId = UUID.randomUUID();
    var actor = actor();
    when(identity.requirePermittedUser()).thenReturn(actor);
    when(identity.requirePermittedUser()).thenReturn(actor);
    var requestWithoutKey = new MockHttpServletRequest();
    requestWithoutKey.addHeader("X-Request-Id", "request-123");

    assertThatThrownBy(() -> controller.activationPreview(course, runId, requestWithoutKey))
        .isInstanceOfSatisfying(
            CodedException.class,
            e -> assertThat(LlmErrorCode.statusOf(e).value()).isEqualTo(400));
    verifyNoInteractions(previews, idempotency);
  }

  @Test
  void activationPreviewRejectsMalformedIdempotencyKeyHeader() {
    UUID course = UUID.randomUUID();
    UUID runId = UUID.randomUUID();
    var actor = actor();
    when(identity.requirePermittedUser()).thenReturn(actor);
    when(identity.requirePermittedUser()).thenReturn(actor);
    var badRequest = new MockHttpServletRequest();
    badRequest.addHeader("Idempotency-Key", "not-a-uuid");
    badRequest.addHeader("X-Request-Id", "request-123");

    assertThatThrownBy(() -> controller.activationPreview(course, runId, badRequest))
        .isInstanceOfSatisfying(
            CodedException.class,
            e -> assertThat(LlmErrorCode.statusOf(e).value()).isEqualTo(400));
    verifyNoInteractions(previews, idempotency);
  }

  @Test
  void activateRejectsMissingRequestIdHeader() {
    UUID course = UUID.randomUUID();
    var actor = actor();
    when(identity.requirePermittedUser()).thenReturn(actor);
    when(identity.requirePermittedUser()).thenReturn(actor);
    var input = new ActivationInput(UUID.randomUUID(), "preview-token", Set.of());
    var requestWithoutRequestId = new MockHttpServletRequest();
    requestWithoutRequestId.addHeader("Idempotency-Key", UUID.randomUUID().toString());

    assertThatThrownBy(() -> controller.activate(course, input, requestWithoutRequestId))
        .isInstanceOfSatisfying(
            CodedException.class,
            e -> assertThat(LlmErrorCode.statusOf(e).value()).isEqualTo(400));
    verifyNoInteractions(activation, idempotency);
  }

  private CallerIdentity actor() {
    return new CallerIdentity("gateway", UUID.randomUUID(), "request", null);
  }

  private MockHttpServletRequest request(UUID key) {
    var request = new MockHttpServletRequest();
    request.addHeader("Idempotency-Key", key.toString());
    request.addHeader("X-Request-Id", "request-123");
    return request;
  }

  @Test
  void activationPreviewRejectsReadOnlyTeacherBeforeIssuingAConfirmation() {
    when(identity.requirePermittedUser()).thenReturn(actor());
    var readOnly = new CalibrationProfileContractController(
        CourseMembershipFixtures.readOnlyTeacher(), lifecycle, identity,
        new CalibrationProfileContractController.CalibrationWorkflowDependencies(
            previews, activation, confirmations, idempotency));
    UUID course = UUID.randomUUID();
    UUID runId = UUID.randomUUID();

    CourseMembershipFixtures.assertWriteForbidden(
        () -> readOnly.activationPreview(course, runId, request(UUID.randomUUID())));

    verifyNoInteractions(previews, confirmations, idempotency);
  }
}
