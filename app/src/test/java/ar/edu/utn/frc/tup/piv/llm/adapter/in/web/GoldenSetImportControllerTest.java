package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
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
    when(identity.require()).thenReturn(actor);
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
    verify(identity).require();
    verify(courses).requireTeacher(course, actor);
  }

  @Test
  void authorizesAndValidatesBatch() {
    var service = mock(GoldenSetImportService.class);
    var identity = mock(GoldenSetAuthorization.class);
    var courses = mock(CourseAuthorization.class);
    var controller = new GoldenSetImportController(service, identity, courses);
    UUID course = UUID.randomUUID(), batch = UUID.randomUUID(), actorId = UUID.randomUUID();
    HttpHeaders headers = new HttpHeaders();
    when(identity.require()).thenReturn(new CallerIdentity("gateway", actorId, null, null));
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
    when(identity.require()).thenReturn(new CallerIdentity("gateway", actorId, null, null));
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
    when(identity.require()).thenReturn(actor);

    var response = controller.commit(course, batch);

    assertThat(response.getStatusCode().value()).isEqualTo(201);
    verify(service).commit(course, batch, actor);
  }
}
