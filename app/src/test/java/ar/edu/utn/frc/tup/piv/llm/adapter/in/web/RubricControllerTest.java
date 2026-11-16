package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.application.service.RecordingTransactionManager.creation;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rubric.RubricVersionResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationIdempotencyPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.RubricVersion;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricPublicationService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpHeaders;

class RubricControllerTest {
  private static final String NEXT_VERSION = "course-rubric-next-version";

  private static final CallerIdentity TEACHER =
      new CallerIdentity("gateway", UUID.randomUUID(), null, null);

  private final RubricPublicationService publication = mock(RubricPublicationService.class);
  private final RubricDraftService drafts = mock(RubricDraftService.class);
  private final GoldenSetAuthorization identityAuthorization = mock(GoldenSetAuthorization.class);
  private final CourseAuthorization courseAuthorization = mock(CourseAuthorization.class);
  private final VerificationIdempotencyPort idempotency = mock(VerificationIdempotencyPort.class);
  private final ObjectMapper mapper = new ObjectMapper();
  private final RubricController controller =
      new RubricController(
          publication, drafts, identityAuthorization, courseAuthorization, creation(idempotency));

  @Test
  void publishValidatesCourseBeforeCallingTheService() {
    UUID courseId = UUID.randomUUID();
    UUID versionId = UUID.randomUUID();
    HttpHeaders headers = new HttpHeaders();
    CallerIdentity actor = new CallerIdentity("admin-service", UUID.randomUUID(), "request", null);
    when(identityAuthorization.requirePermittedUserOrService()).thenReturn(actor);
    when(publication.publish(courseId, versionId, actor)).thenReturn(new ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationExpirationService.RecalibrationNotice(false));

    controller.publish(courseId, versionId);

    var order =
        org.mockito.Mockito.inOrder(identityAuthorization, courseAuthorization, publication);
    order.verify(identityAuthorization).requirePermittedUserOrService();
    order.verify(courseAuthorization).requireCourseMutation(courseId, actor);
    order.verify(publication).publish(courseId, versionId, actor);
  }

  @Test
  void withoutAKeyTheNextVersionIsCreatedAsBefore() {
    UUID course = UUID.randomUUID(), version = UUID.randomUUID();
    var next = draft();
    when(identityAuthorization.requirePermittedUserOrService()).thenReturn(TEACHER);
    when(drafts.createNextVersion(course, version, TEACHER)).thenReturn(next);

    var response = controller.createNextVersion(course, version, null);

    assertThat(response.getStatusCode().value()).isEqualTo(201);
    assertThat(response.getBody()).isEqualTo(RubricVersionResponse.from(next));
    verify(courseAuthorization).requireCourseMutation(course, TEACHER);
    verify(idempotency, never()).replay(any(), any(), any(), any());
  }

  @Test
  void theFirstNextVersionWithAKeyStoresTheCreatedDraft() {
    UUID course = UUID.randomUUID(), version = UUID.randomUUID(), key = UUID.randomUUID();
    var next = draft();
    when(identityAuthorization.requirePermittedUserOrService()).thenReturn(TEACHER);
    when(idempotency.replay(eq(NEXT_VERSION), eq(TEACHER), eq(key), any()))
        .thenReturn(Optional.empty());
    when(drafts.createNextVersion(course, version, TEACHER)).thenReturn(next);

    var response = controller.createNextVersion(course, version, key);

    assertThat(response.getBody()).isEqualTo(RubricVersionResponse.from(next));
    verify(idempotency).complete(eq(NEXT_VERSION), eq(TEACHER), eq(key), eq(next.id()), any());
  }

  @Test
  void aRetryWithTheSameKeyReturnsTheCurrentDraftWithoutCreatingAnother() {
    UUID course = UUID.randomUUID(), version = UUID.randomUUID(), key = UUID.randomUUID();
    // Autoguardado después del primer pedido: el reintento trae la revisión vigente.
    var current = new RubricVersion(
        UUID.randomUUID(), UUID.randomUUID(), 2, "Rúbrica", "DRAFT", 3L, null, List.of());
    when(identityAuthorization.requirePermittedUserOrService()).thenReturn(TEACHER);
    when(idempotency.replay(eq(NEXT_VERSION), eq(TEACHER), eq(key), any()))
        .thenReturn(Optional.of(mapper.createObjectNode().put("id", current.id().toString())));
    when(drafts.get(course, current.id())).thenReturn(current);

    var response = controller.createNextVersion(course, version, key);

    assertThat(response.getStatusCode().value()).isEqualTo(201);
    assertThat(response.getBody()).isEqualTo(RubricVersionResponse.from(current));
    assertThat(response.getBody().revision()).isEqualTo(3L);
    assertThat(response.getHeaders().getLocation())
        .hasToString("/api/llm/courses/" + course + "/rubrics/" + current.id());
    verify(drafts, never()).createNextVersion(any(), any(), any());
  }

  @Test
  void aRetryWhoseDraftNoLongerExistsCreatesANewOne() {
    UUID course = UUID.randomUUID(), version = UUID.randomUUID(), key = UUID.randomUUID();
    UUID gone = UUID.randomUUID();
    var fresh = draft();
    when(identityAuthorization.requirePermittedUserOrService()).thenReturn(TEACHER);
    when(idempotency.replay(eq(NEXT_VERSION), eq(TEACHER), eq(key), any()))
        .thenReturn(Optional.of(mapper.createObjectNode().put("id", gone.toString())));
    when(drafts.get(course, gone)).thenThrow(new ResourceNotFoundException("no existe"));
    when(drafts.createNextVersion(course, version, TEACHER)).thenReturn(fresh);

    var response = controller.createNextVersion(course, version, key);

    assertThat(response.getBody()).isEqualTo(RubricVersionResponse.from(fresh));
    verify(idempotency).complete(eq(NEXT_VERSION), eq(TEACHER), eq(key), eq(fresh.id()), any());
  }

  @Test
  void theSameKeyFromAnotherVersionHashesDifferently() {
    UUID course = UUID.randomUUID(), key = UUID.randomUUID();
    when(identityAuthorization.requirePermittedUserOrService()).thenReturn(TEACHER);
    when(drafts.createNextVersion(eq(course), any(), eq(TEACHER))).thenReturn(draft());
    var hashes = ArgumentCaptor.forClass(String.class);
    when(idempotency.replay(eq(NEXT_VERSION), eq(TEACHER), eq(key), hashes.capture()))
        .thenReturn(Optional.empty());

    controller.createNextVersion(course, UUID.randomUUID(), key);
    controller.createNextVersion(course, UUID.randomUUID(), key);

    assertThat(hashes.getAllValues().get(0)).hasSize(64)
        .isNotEqualTo(hashes.getAllValues().get(1));
  }

  @Test
  void aFailedNextVersionStoresNothing() {
    UUID course = UUID.randomUUID(), version = UUID.randomUUID(), key = UUID.randomUUID();
    when(identityAuthorization.requirePermittedUserOrService()).thenReturn(TEACHER);
    when(idempotency.replay(eq(NEXT_VERSION), eq(TEACHER), eq(key), any()))
        .thenReturn(Optional.empty());
    when(drafts.createNextVersion(course, version, TEACHER))
        .thenThrow(new IllegalStateException("no publicada"));

    assertThatThrownBy(() -> controller.createNextVersion(course, version, key))
        .isInstanceOf(IllegalStateException.class);
    verify(idempotency, never()).release(any(), any(), any());
    verify(idempotency, never()).complete(any(), any(), any(), any(), any());
  }

  @Test
  void anUnreadableStoredResponseIsAConflict() {
    UUID key = UUID.randomUUID();
    when(identityAuthorization.requirePermittedUserOrService()).thenReturn(TEACHER);
    when(idempotency.replay(eq(NEXT_VERSION), eq(TEACHER), eq(key), any()))
        .thenReturn(Optional.of(mapper.createObjectNode().put("id", "no-es-uuid")));

    assertThatThrownBy(
            () -> controller.createNextVersion(UUID.randomUUID(), UUID.randomUUID(), key))
        .isInstanceOf(IllegalStateException.class);
  }

  private static RubricVersion draft() {
    return new RubricVersion(
        UUID.randomUUID(), UUID.randomUUID(), 2, "Rúbrica", "DRAFT", 1L, null, List.of());
  }
}
