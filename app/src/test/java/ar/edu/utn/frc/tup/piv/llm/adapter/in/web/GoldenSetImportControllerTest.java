package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseMembershipFixtures.assertWriteForbidden;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseMembershipFixtures.readOnlyTeacher;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.goldenset.ImportBatchResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.GoldenSetImportService;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.ImportBatch;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;

class GoldenSetImportControllerTest {
  @Test
  void authorizesAndCreatesImportBatch() {
    var service = mock(GoldenSetImportService.class);
    var identity = mock(GoldenSetAuthorization.class);
    var courses = mock(CourseAuthorization.class);
    var controller = new GoldenSetImportController(service, identity, courses);
    UUID course = UUID.randomUUID(),
        version = UUID.randomUUID(),
        key = UUID.randomUUID(),
        actorId = UUID.randomUUID();
    HttpHeaders headers = new HttpHeaders();
    CallerIdentity actor = new CallerIdentity("gateway", actorId, null, null);
    when(identity.requirePermittedUserOrService()).thenReturn(actor);
    var row =
        JsonNodeFactory.instance
            .objectNode()
            .put("reference_scores", 80)
            .put("score_justifications", "ok");
    var request = new GoldenSetImportController.ImportRequest(version, "JSON", List.of(row));
    var expected = new ImportBatch(UUID.randomUUID(), version, "JSON", "DRAFT", 1);
    when(service.create(any(GoldenSetImportService.CreateRequest.class))).thenReturn(expected);

    var response = controller.create(course, request, key);

    assertThat(response.getStatusCode().value()).isEqualTo(201);
    assertThat(response.getBody()).isEqualTo(ImportBatchResponse.from(expected));
    var captor =
        org.mockito.ArgumentCaptor.forClass(GoldenSetImportService.CreateRequest.class);
    verify(service).create(captor.capture());
    var internalRow = captor.getValue().rows().get(0);
    assertThat(internalRow.has("referenceScores")).isTrue();
    assertThat(internalRow.has("reference_scores")).isFalse();
    assertThat(internalRow.has("scoreJustifications")).isTrue();
    assertThat(internalRow.has("score_justifications")).isFalse();
    verify(identity).requirePermittedUserOrService();
    verify(courses).requireCourseMutation(course, actor);
  }

  @Test
  void authorizesAndValidatesBatch() {
    var service = mock(GoldenSetImportService.class);
    var identity = mock(GoldenSetAuthorization.class);
    var courses = mock(CourseAuthorization.class);
    var controller = new GoldenSetImportController(service, identity, courses);
    UUID course = UUID.randomUUID(), batch = UUID.randomUUID(), actorId = UUID.randomUUID();
    HttpHeaders headers = new HttpHeaders();
    when(identity.requirePermittedUserOrService()).thenReturn(new CallerIdentity("gateway", actorId, null, null));
    var expected = new ImportBatch(batch, null, null, "READY", 0);
    when(service.validate(course, batch)).thenReturn(expected);

    var result = controller.validate(course, batch);

    assertThat(result.state()).isEqualTo("READY");
    verify(service).validate(course, batch);
  }

  @Test
  void authorizesAndReplacesRow() {
    var service = mock(GoldenSetImportService.class);
    var identity = mock(GoldenSetAuthorization.class);
    var courses = mock(CourseAuthorization.class);
    var controller = new GoldenSetImportController(service, identity, courses);
    UUID course = UUID.randomUUID(), batch = UUID.randomUUID(), actorId = UUID.randomUUID();
    HttpHeaders headers = new HttpHeaders();
    when(identity.requirePermittedUserOrService()).thenReturn(new CallerIdentity("gateway", actorId, null, null));
    var payload = JsonNodeFactory.instance.objectNode().put("reference_scores", 80);

    controller.replace(course, batch, 1, payload);

    var captor = org.mockito.ArgumentCaptor.forClass(com.fasterxml.jackson.databind.JsonNode.class);
    verify(service).replaceRow(eq(course), eq(batch), eq(1), captor.capture());
    assertThat(captor.getValue().has("referenceScores")).isTrue();
    assertThat(captor.getValue().has("reference_scores")).isFalse();
  }

  @Test
  void authorizesAndCommitsBatch() {
    var service = mock(GoldenSetImportService.class);
    var identity = mock(GoldenSetAuthorization.class);
    var courses = mock(CourseAuthorization.class);
    var controller = new GoldenSetImportController(service, identity, courses);
    UUID course = UUID.randomUUID(), batch = UUID.randomUUID(), actorId = UUID.randomUUID();
    HttpHeaders headers = new HttpHeaders();
    CallerIdentity actor = new CallerIdentity("gateway", actorId, null, null);
    when(identity.requirePermittedUserOrService()).thenReturn(actor);

    var response = controller.commit(course, batch);

    assertThat(response.getStatusCode().value()).isEqualTo(201);
    verify(service).commit(course, batch, actor);
  }

  @Test
  void aReadOnlyTeacherCannotCreateAnImportBatch() {
    var service = mock(GoldenSetImportService.class);
    var identity = mock(GoldenSetAuthorization.class);
    var controller = new GoldenSetImportController(service, identity, readOnlyTeacher());
    UUID course = UUID.randomUUID(), version = UUID.randomUUID();
    when(identity.requirePermittedUserOrService())
        .thenReturn(new CallerIdentity("gateway", UUID.randomUUID(), null, null));
    var request = new GoldenSetImportController.ImportRequest(version, "JSON", List.of());

    assertWriteForbidden(() -> controller.create(course, request, UUID.randomUUID()));
    verify(service, never()).create(any());
  }

  @Test
  void aReadOnlyTeacherCannotValidateABatch() {
    var service = mock(GoldenSetImportService.class);
    var identity = mock(GoldenSetAuthorization.class);
    var controller = new GoldenSetImportController(service, identity, readOnlyTeacher());
    UUID course = UUID.randomUUID(), batch = UUID.randomUUID();
    when(identity.requirePermittedUserOrService())
        .thenReturn(new CallerIdentity("gateway", UUID.randomUUID(), null, null));

    assertWriteForbidden(() -> controller.validate(course, batch));
    verify(service, never()).validate(any(), any());
  }

  @Test
  void aReadOnlyTeacherCannotReplaceARow() {
    var service = mock(GoldenSetImportService.class);
    var identity = mock(GoldenSetAuthorization.class);
    var controller = new GoldenSetImportController(service, identity, readOnlyTeacher());
    UUID course = UUID.randomUUID(), batch = UUID.randomUUID();
    when(identity.requirePermittedUserOrService())
        .thenReturn(new CallerIdentity("gateway", UUID.randomUUID(), null, null));
    var payload = JsonNodeFactory.instance.objectNode().put("reference_scores", 80);

    assertWriteForbidden(() -> controller.replace(course, batch, 1, payload));
    verify(service, never()).replaceRow(any(), any(), anyInt(), any());
  }

  @Test
  void aReadOnlyTeacherCannotCommitABatch() {
    var service = mock(GoldenSetImportService.class);
    var identity = mock(GoldenSetAuthorization.class);
    var controller = new GoldenSetImportController(service, identity, readOnlyTeacher());
    UUID course = UUID.randomUUID(), batch = UUID.randomUUID();
    when(identity.requirePermittedUserOrService())
        .thenReturn(new CallerIdentity("gateway", UUID.randomUUID(), null, null));

    assertWriteForbidden(() -> controller.commit(course, batch));
    verify(service, never()).commit(any(), any(), any());
  }
}
