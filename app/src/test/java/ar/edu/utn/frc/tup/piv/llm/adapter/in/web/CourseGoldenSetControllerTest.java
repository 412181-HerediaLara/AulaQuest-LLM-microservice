package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.application.service.RecordingTransactionManager.creation;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseMembershipFixtures.assertWriteForbidden;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseMembershipFixtures.readOnlyTeacher;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseMembershipFixtures.writerTeacher;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.goldenset.CourseGoldenSetVersionResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.goldenset.GoldenSetCaseInputRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.goldenset.GoldenSetCaseSummaryResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.goldenset.GoldenSetDetailsBatchRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationIdempotencyPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseGoldenSetService;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.CourseGoldenSetVersion;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetCaseSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetDetail;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;

class CourseGoldenSetControllerTest {
  private static final String NEXT_VERSION = "course-golden-set-next-version";

  private static final CallerIdentity TEACHER =
      new CallerIdentity("gateway", UUID.randomUUID(), null, null);

  @Test
  void batchDetailsRequestUsesSnakeCaseAndAcceptsLegacyCamelCase() throws Exception {
    UUID version = UUID.randomUUID();
    var mapper = new com.fasterxml.jackson.databind.ObjectMapper();

    assertThat(mapper.writeValueAsString(new GoldenSetDetailsBatchRequest(List.of(version))))
        .isEqualTo("{\"version_ids\":[\"" + version + "\"]}");
    assertThat(mapper.readValue(
        "{\"version_ids\":[\"" + version + "\"]}", GoldenSetDetailsBatchRequest.class)
        .versionIds()).containsExactly(version);
    assertThat(mapper.readValue(
        "{\"versionIds\":[\"" + version + "\"]}", GoldenSetDetailsBatchRequest.class)
        .versionIds()).containsExactly(version);
  }

  @Test
  void authorizesTheCourseBeforeCopyingTheBase() {
    var service = mock(CourseGoldenSetService.class);
    var identity = mock(GoldenSetAuthorization.class);
    var courses = mock(CourseAuthorization.class);
    var controller = goldenSetController(service, identity, courses);
    UUID course = UUID.randomUUID(), base = UUID.randomUUID();
    HttpHeaders headers = new HttpHeaders();
    CallerIdentity actor = new CallerIdentity("gateway", UUID.randomUUID(), null, null);
    CourseGoldenSetVersion copy =
        new CourseGoldenSetVersion(UUID.randomUUID(), UUID.randomUUID(), 1, "DRAFT", base);
    when(identity.requirePermittedUserOrService()).thenReturn(actor);
    when(service.copyFromPublishedBase(course, base, actor)).thenReturn(copy);

    var response = controller.copyFromBase(course, base);

    assertThat(response.getStatusCode().value()).isEqualTo(201);
    var order = org.mockito.Mockito.inOrder(identity, courses, service);
    order.verify(identity).requirePermittedUserOrService();
    order.verify(courses).requireCourseMutation(course, actor);
    order.verify(service).copyFromPublishedBase(course, base, actor);
  }

  @Test
  void authorizesTheCourseBeforeListingItsGoldenSets() {
    var service = mock(CourseGoldenSetService.class);
    var identity = mock(GoldenSetAuthorization.class);
    var courses = mock(CourseAuthorization.class);
    var controller = goldenSetController(service, identity, courses);
    UUID course = UUID.randomUUID();
    HttpHeaders headers = new HttpHeaders();
    CallerIdentity actor = new CallerIdentity("gateway", UUID.randomUUID(), null, null);
    when(identity.requirePermittedUserOrService()).thenReturn(actor);
    when(service.list(course)).thenReturn(java.util.List.of());
    assertThat(controller.list(course).items()).isEmpty();
    verify(courses).requireCourseTeacher(course, actor);
  }

  @Test
  void batchDetailsRequiresCourseTeacherBeforeQueryingDetails() {
    var service = mock(CourseGoldenSetService.class);
    var identity = mock(GoldenSetAuthorization.class);
    var courses = mock(CourseAuthorization.class);
    var controller = goldenSetController(service, identity, courses);
    UUID course = UUID.randomUUID(), version = UUID.randomUUID();
    when(identity.requirePermittedUserOrService()).thenReturn(TEACHER);
    when(service.getDetails(course, List.of(version))).thenReturn(List.of());

    assertThat(controller.getDetailsBatch(course, new GoldenSetDetailsBatchRequest(List.of(version))).items())
        .isEmpty();
    var order = org.mockito.Mockito.inOrder(identity, courses, service);
    order.verify(identity).requirePermittedUserOrService();
    order.verify(courses).requireCourseTeacher(course, TEACHER);
    order.verify(service).getDetails(course, List.of(version));
  }

  @Test
  void authorizesAndPublishesVersion() {
    var service = mock(CourseGoldenSetService.class);
    var identity = mock(GoldenSetAuthorization.class);
    var courses = mock(CourseAuthorization.class);
    var controller = goldenSetController(service, identity, courses);
    UUID course = UUID.randomUUID(), version = UUID.randomUUID();
    HttpHeaders headers = new HttpHeaders();
    CallerIdentity actor = new CallerIdentity("gateway", UUID.randomUUID(), null, null);
    when(identity.requirePermittedUserOrService()).thenReturn(actor);

    when(service.publish(course, version, actor))
        .thenReturn(new ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationExpirationService.RecalibrationNotice(false));

    var response = controller.publish(course, version);

    assertThat(response.getStatusCode().value()).isEqualTo(200);
    assertThat(response.getBody().recalibrationRequired()).isFalse();
    verify(courses).requireCourseMutation(course, actor);
    verify(service).publish(course, version, actor);
  }

  @Test
  void authorizesAndCreatesNextVersion() {
    var service = mock(CourseGoldenSetService.class);
    var identity = mock(GoldenSetAuthorization.class);
    var courses = mock(CourseAuthorization.class);
    var controller = goldenSetController(service, identity, courses);
    UUID course = UUID.randomUUID(), version = UUID.randomUUID();
    HttpHeaders headers = new HttpHeaders();
    CallerIdentity actor = new CallerIdentity("gateway", UUID.randomUUID(), null, null);
    when(identity.requirePermittedUserOrService()).thenReturn(actor);
    CourseGoldenSetVersion next =
        new CourseGoldenSetVersion(UUID.randomUUID(), UUID.randomUUID(), 2, "DRAFT", version);
    when(service.createNextVersion(course, version, actor)).thenReturn(next);

    var response = controller.createNextVersion(course, version, null);

    assertThat(response.getStatusCode().value()).isEqualTo(201);
    assertThat(response.getBody()).isEqualTo(CourseGoldenSetVersionResponse.from(next));
    verify(courses).requireCourseMutation(course, actor);
    verify(service).createNextVersion(course, version, actor);
  }

  @Test
  void theFirstNextVersionWithAKeyStoresTheCreatedDraft() {
    var service = mock(CourseGoldenSetService.class);
    var idempotency = mock(VerificationIdempotencyPort.class);
    var controller = new CourseGoldenSetController(
        service, identityOf(TEACHER), writerTeacher(), creation(idempotency));
    UUID course = UUID.randomUUID(), version = UUID.randomUUID(), key = UUID.randomUUID();
    CourseGoldenSetVersion next =
        new CourseGoldenSetVersion(UUID.randomUUID(), UUID.randomUUID(), 2, "DRAFT", version);
    when(idempotency.replay(eq(NEXT_VERSION), eq(TEACHER), eq(key), any()))
        .thenReturn(Optional.empty());
    when(service.createNextVersion(course, version, TEACHER)).thenReturn(next);

    var response = controller.createNextVersion(course, version, key);

    assertThat(response.getStatusCode().value()).isEqualTo(201);
    assertThat(response.getBody()).isEqualTo(CourseGoldenSetVersionResponse.from(next));
    verify(idempotency).complete(eq(NEXT_VERSION), eq(TEACHER), eq(key), eq(next.id()), any());
  }

  @Test
  void aRetryWithTheSameKeyReturnsTheCurrentDraftWithoutCreatingAnother() {
    var service = mock(CourseGoldenSetService.class);
    var idempotency = mock(VerificationIdempotencyPort.class);
    var controller = new CourseGoldenSetController(
        service, identityOf(TEACHER), writerTeacher(), creation(idempotency));
    UUID course = UUID.randomUUID(), version = UUID.randomUUID(), key = UUID.randomUUID();
    // Publicado después del primer pedido: el reintento lo muestra como está ahora.
    var current =
        new CourseGoldenSetVersion(UUID.randomUUID(), UUID.randomUUID(), 2, "PUBLISHED", version);
    when(idempotency.replay(eq(NEXT_VERSION), eq(TEACHER), eq(key), any()))
        .thenReturn(Optional.of(storedId(current.id())));
    when(service.findVersion(course, current.id())).thenReturn(Optional.of(current));

    var response = controller.createNextVersion(course, version, key);

    assertThat(response.getStatusCode().value()).isEqualTo(201);
    assertThat(response.getBody()).isEqualTo(CourseGoldenSetVersionResponse.from(current));
    assertThat(response.getHeaders().getLocation()).hasToString(
        "/api/llm/courses/" + course + "/golden-sets/" + current.id());
    verify(service, never()).createNextVersion(any(), any(), any());
  }

  @Test
  void aRetryAfterTheDraftWasDeletedCreatesANewOne() {
    var service = mock(CourseGoldenSetService.class);
    var idempotency = mock(VerificationIdempotencyPort.class);
    var controller = new CourseGoldenSetController(
        service, identityOf(TEACHER), writerTeacher(), creation(idempotency));
    UUID course = UUID.randomUUID(), version = UUID.randomUUID(), key = UUID.randomUUID();
    UUID deleted = UUID.randomUUID();
    CourseGoldenSetVersion fresh =
        new CourseGoldenSetVersion(UUID.randomUUID(), UUID.randomUUID(), 2, "DRAFT", version);
    when(idempotency.replay(eq(NEXT_VERSION), eq(TEACHER), eq(key), any()))
        .thenReturn(Optional.of(storedId(deleted)));
    when(service.findVersion(course, deleted)).thenReturn(Optional.empty());
    when(service.createNextVersion(course, version, TEACHER)).thenReturn(fresh);

    var response = controller.createNextVersion(course, version, key);

    assertThat(response.getBody()).isEqualTo(CourseGoldenSetVersionResponse.from(fresh));
    verify(idempotency).complete(eq(NEXT_VERSION), eq(TEACHER), eq(key), eq(fresh.id()), any());
  }

  @Test
  void theSameKeyFromAnotherVersionHashesDifferently() {
    var service = mock(CourseGoldenSetService.class);
    var idempotency = mock(VerificationIdempotencyPort.class);
    var controller = new CourseGoldenSetController(
        service, identityOf(TEACHER), writerTeacher(), creation(idempotency));
    UUID course = UUID.randomUUID(), key = UUID.randomUUID();
    when(service.createNextVersion(eq(course), any(), eq(TEACHER))).thenReturn(
        new CourseGoldenSetVersion(UUID.randomUUID(), UUID.randomUUID(), 2, "DRAFT", null));
    var hashes = org.mockito.ArgumentCaptor.forClass(String.class);
    when(idempotency.replay(eq(NEXT_VERSION), eq(TEACHER), eq(key), hashes.capture()))
        .thenReturn(Optional.empty());

    controller.createNextVersion(course, UUID.randomUUID(), key);
    controller.createNextVersion(course, UUID.randomUUID(), key);

    assertThat(hashes.getAllValues().get(0)).hasSize(64)
        .isNotEqualTo(hashes.getAllValues().get(1));
  }

  @Test
  void aFailedNextVersionStoresNothing() {
    var service = mock(CourseGoldenSetService.class);
    var idempotency = mock(VerificationIdempotencyPort.class);
    var controller = new CourseGoldenSetController(
        service, identityOf(TEACHER), writerTeacher(), creation(idempotency));
    UUID course = UUID.randomUUID(), version = UUID.randomUUID(), key = UUID.randomUUID();
    when(idempotency.replay(eq(NEXT_VERSION), eq(TEACHER), eq(key), any()))
        .thenReturn(Optional.empty());
    when(service.createNextVersion(course, version, TEACHER))
        .thenThrow(new IllegalStateException("no publicada"));

    assertThatThrownBy(() -> controller.createNextVersion(course, version, key))
        .isInstanceOf(IllegalStateException.class);
    verify(idempotency, never()).release(any(), any(), any());
    verify(idempotency, never()).complete(any(), any(), any(), any(), any());
  }

  @Test
  void anUnreadableStoredResponseIsAConflict() {
    var idempotency = mock(VerificationIdempotencyPort.class);
    var controller = new CourseGoldenSetController(mock(CourseGoldenSetService.class),
        identityOf(TEACHER), writerTeacher(), creation(idempotency));
    UUID key = UUID.randomUUID();
    when(idempotency.replay(eq(NEXT_VERSION), eq(TEACHER), eq(key), any()))
        .thenReturn(Optional.of(new ObjectMapper().createObjectNode().put("id", "no-es-uuid")));

    assertThatThrownBy(() -> controller.createNextVersion(UUID.randomUUID(), UUID.randomUUID(), key))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void aReadOnlyTeacherCannotCopyFromBase() {
    var service = mock(CourseGoldenSetService.class);
    var controller = goldenSetController(service, identityOf(TEACHER), readOnlyTeacher());
    UUID course = UUID.randomUUID(), base = UUID.randomUUID();

    assertWriteForbidden(() -> controller.copyFromBase(course, base));
    verify(service, never()).copyFromPublishedBase(any(), any(), any());
  }

  @Test
  void aReadOnlyTeacherCannotCreateAGoldenSet() {
    var service = mock(CourseGoldenSetService.class);
    var controller = goldenSetController(service, identityOf(TEACHER), readOnlyTeacher());
    UUID course = UUID.randomUUID();

    assertWriteForbidden(
        () -> controller.create(course, new CourseGoldenSetController.CreateGoldenSetDraft("x")));
    verify(service, never()).createDraft(any(), any(), any());
  }

  @Test
  void aReadOnlyTeacherCannotAddACase() {
    var service = mock(CourseGoldenSetService.class);
    var controller = goldenSetController(service, identityOf(TEACHER), readOnlyTeacher());
    UUID course = UUID.randomUUID(), version = UUID.randomUUID();
    var input = new GoldenSetCaseInputRequest(null, null, null, "autor", null, null);

    assertWriteForbidden(() -> controller.addCase(course, version, input));
    verify(service, never()).addCase(any(), any(), any(), any());
  }

  @Test
  void aReadOnlyTeacherCannotUpdateACase() {
    var service = mock(CourseGoldenSetService.class);
    var controller = goldenSetController(service, identityOf(TEACHER), readOnlyTeacher());
    UUID course = UUID.randomUUID(), version = UUID.randomUUID(), caseId = UUID.randomUUID();
    var input = new GoldenSetCaseInputRequest(null, null, null, "autor", null, null);

    assertWriteForbidden(() -> controller.updateCase(course, version, caseId, input));
    verify(service, never()).updateCase(any(), any(), any(), any(), any());
  }

  @Test
  void aReadOnlyTeacherCannotPublish() {
    var service = mock(CourseGoldenSetService.class);
    var controller = goldenSetController(service, identityOf(TEACHER), readOnlyTeacher());
    UUID course = UUID.randomUUID(), version = UUID.randomUUID();

    assertWriteForbidden(() -> controller.publish(course, version));
    verify(service, never()).publish(any(), any(), any());
  }

  @Test
  void aReadOnlyTeacherCannotCreateTheNextVersion() {
    var service = mock(CourseGoldenSetService.class);
    var controller = goldenSetController(service, identityOf(TEACHER), readOnlyTeacher());
    UUID course = UUID.randomUUID(), version = UUID.randomUUID();

    assertWriteForbidden(() -> controller.createNextVersion(course, version, null));
    verify(service, never()).createNextVersion(any(), any(), any());
  }

  @Test
  void aReadOnlyTeacherCannotDeleteADraft() {
    var service = mock(CourseGoldenSetService.class);
    var controller = goldenSetController(service, identityOf(TEACHER), readOnlyTeacher());
    UUID course = UUID.randomUUID(), version = UUID.randomUUID();

    assertWriteForbidden(() -> controller.deleteUnusedDraft(course, version));
    verify(service, never()).deleteUnusedDraft(any(), any(), any());
  }

  @Test
  void aWriterTeacherCreatesADraft() {
    var service = mock(CourseGoldenSetService.class);
    var controller = goldenSetController(service, identityOf(TEACHER), writerTeacher());
    UUID course = UUID.randomUUID();
    var draft = new CourseGoldenSetVersion(UUID.randomUUID(), UUID.randomUUID(), 1, "DRAFT", null);
    when(service.createDraft(course, "Borrador", TEACHER)).thenReturn(draft);

    var response =
        controller.create(course, new CourseGoldenSetController.CreateGoldenSetDraft("Borrador"));

    assertThat(response.getStatusCode().value()).isEqualTo(201);
    assertThat(response.getBody()).isEqualTo(CourseGoldenSetVersionResponse.from(draft));
  }

  @Test
  void aWriterTeacherAddsACase() {
    var service = mock(CourseGoldenSetService.class);
    var controller = goldenSetController(service, identityOf(TEACHER), writerTeacher());
    UUID course = UUID.randomUUID(), version = UUID.randomUUID();
    var input = new GoldenSetCaseInputRequest(null, null, null, "autor", null, null);
    var added = new GoldenSetCaseSummary(UUID.randomUUID(), 1, "autor", "PENDING");
    when(service.addCase(eq(course), eq(version), any(), eq(TEACHER))).thenReturn(added);

    var response = controller.addCase(course, version, input);

    assertThat(response.getStatusCode().value()).isEqualTo(201);
    assertThat(response.getBody()).isEqualTo(GoldenSetCaseSummaryResponse.from(added));
  }

  @Test
  void aWriterTeacherUpdatesACase() {
    var service = mock(CourseGoldenSetService.class);
    var controller = goldenSetController(service, identityOf(TEACHER), writerTeacher());
    UUID course = UUID.randomUUID(), version = UUID.randomUUID(), caseId = UUID.randomUUID();
    var input = new GoldenSetCaseInputRequest(null, null, null, "autor", null, null);
    var updated = new GoldenSetCaseSummary(caseId, 1, "autor", "PENDING");
    when(service.updateCase(eq(course), eq(version), eq(caseId), any(), eq(TEACHER)))
        .thenReturn(updated);

    assertThat(controller.updateCase(course, version, caseId, input))
        .isEqualTo(GoldenSetCaseSummaryResponse.from(updated));
  }

  @Test
  void aWriterTeacherDeletesAnUnusedDraft() {
    var service = mock(CourseGoldenSetService.class);
    var controller = goldenSetController(service, identityOf(TEACHER), writerTeacher());
    UUID course = UUID.randomUUID(), version = UUID.randomUUID();

    var response = controller.deleteUnusedDraft(course, version);

    assertThat(response.getStatusCode().value()).isEqualTo(204);
    verify(service).deleteUnusedDraft(course, version, TEACHER);
  }

  @Test
  void aReadOnlyTeacherReadsTheListAndTheDetail() {
    var service = mock(CourseGoldenSetService.class);
    var controller = goldenSetController(service, identityOf(TEACHER), readOnlyTeacher());
    UUID course = UUID.randomUUID(), version = UUID.randomUUID();
    when(service.list(course)).thenReturn(List.of());
    when(service.get(course, version))
        .thenReturn(new GoldenSetDetail(version, null, "Base", 1, "DRAFT", null, List.of()));

    assertThat(controller.list(course).items()).isEmpty();
    assertThat(controller.get(course, version).id()).isEqualTo(version);
  }

  private static GoldenSetAuthorization identityOf(CallerIdentity actor) {
    var identity = mock(GoldenSetAuthorization.class);
    when(identity.requirePermittedUserOrService()).thenReturn(actor);
    return identity;
  }

  private static JsonNode storedId(UUID id) {
    return new ObjectMapper().createObjectNode().put("id", id.toString());
  }

  private static CourseGoldenSetController goldenSetController(
      CourseGoldenSetService service, GoldenSetAuthorization identity, CourseAuthorization courses) {
    return new CourseGoldenSetController(service, identity, courses,
        creation(mock(VerificationIdempotencyPort.class)));
  }
}
