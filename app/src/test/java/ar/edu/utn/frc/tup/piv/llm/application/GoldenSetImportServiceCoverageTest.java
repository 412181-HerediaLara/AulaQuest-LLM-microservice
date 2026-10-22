package ar.edu.utn.frc.tup.piv.llm.application.service;

import static ar.edu.utn.frc.tup.piv.llm.application.service.CodedAssertions.assertCoded;
import static ar.edu.utn.frc.tup.piv.llm.application.service.CodedAssertions.assertFieldRequired;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuditRecordPort;
import ar.edu.utn.frc.tup.piv.llm.application.model.GoldenSetImportRequest;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GoldenSetImportPort;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.ImportBatch;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.ImportRow;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class GoldenSetImportServiceCoverageTest {
  private final ObjectMapper mapper = new ObjectMapper();

  @Test
  void recordsImportCommitAuditWhenAuditIsConfigured() {
    var imports = mock(GoldenSetImportPort.class);
    var audit = mock(AuditRecordPort.class);
    var service = new GoldenSetImportService(imports, mapper, audit);
    UUID course = UUID.randomUUID(), batch = UUID.randomUUID(), version = UUID.randomUUID();
    CallerIdentity actor = new CallerIdentity("gateway", UUID.randomUUID(), null, null);
    when(imports.claimReady(course, batch)).thenReturn(Optional.of(version));

    service.commit(course, batch, actor);

    verify(imports).insertCases(batch, version);
    verify(imports).complete(batch);
    verify(audit)
        .record(
            eq("golden_set.import_committed"),
            eq("golden-set-version"),
            eq(version),
            eq(actor),
            any());
  }

  @Test
  void createsBatchWithAnonymizedRows() {
    var imports = mock(GoldenSetImportPort.class);
    var service = new GoldenSetImportService(imports, mapper);
    UUID course = UUID.randomUUID(),
        version = UUID.randomUUID(),
        key = UUID.randomUUID(),
        actor = UUID.randomUUID();
    ObjectNode row = mapper.createObjectNode().put("author", "Docente").put("studentId", "s-1");
    var batch = new ImportBatch(UUID.randomUUID(), version, "JSON", "DRAFT", 1);
    when(imports.create(any(GoldenSetImportRequest.class)))
        .thenReturn(Optional.of(batch));
    assertThat(
            service.create(
                new GoldenSetImportService.CreateRequest(
                    course, version, "JSON", List.of(row), key, actor)))
        .isEqualTo(batch);
    var request =
        org.mockito.ArgumentCaptor.forClass(GoldenSetImportRequest.class);
    verify(imports).create(request.capture());
    assertThat(request.getValue().course()).isEqualTo(course);
    assertThat(request.getValue().rows()).hasSize(1);
    assertThat(request.getValue().rows().get(0).has("studentId")).isFalse();
  }

  @Test
  void acceptsCsvFormat() {
    var imports = mock(GoldenSetImportPort.class);
    var service = new GoldenSetImportService(imports, mapper);
    UUID course = UUID.randomUUID(),
        version = UUID.randomUUID(),
        key = UUID.randomUUID(),
        actor = UUID.randomUUID();
    when(imports.create(any(GoldenSetImportRequest.class)))
        .thenReturn(Optional.of(new ImportBatch(UUID.randomUUID(), version, "CSV", "DRAFT", 1)));
    var result =
        service.create(
            new GoldenSetImportService.CreateRequest(
                course, version, "CSV", List.of(mapper.createObjectNode()), key, actor));
    assertThat(result.format()).isEqualTo("CSV");
  }

  @Test
  void rejectsWhenVersionIsNotACourseDraft() {
    var imports = mock(GoldenSetImportPort.class);
    var service = new GoldenSetImportService(imports, mapper);
    UUID course = UUID.randomUUID(),
        version = UUID.randomUUID(),
        key = UUID.randomUUID(),
        actor = UUID.randomUUID();
    when(imports.create(any(GoldenSetImportRequest.class)))
        .thenReturn(Optional.empty());
    assertThatThrownBy(
            () ->
                service.create(
                    new GoldenSetImportService.CreateRequest(
                        course,
                        version,
                        "JSON",
                        List.of(mapper.createObjectNode()),
                        key,
                        actor)))
        .satisfies(
            error ->
                assertCoded(
                    error,
                    "LLM_RESOURCE_NOT_DRAFT",
                    HttpStatus.CONFLICT,
                    Map.of("resourceType", "goldenSet")))
        .hasMessage("El Golden Set no es un borrador del curso");
  }

  @Test
  void rejectsUnknownFormatsAndEmptyRows() {
    var service = new GoldenSetImportService(mock(GoldenSetImportPort.class), mapper);
    UUID id = UUID.randomUUID();
    assertThatThrownBy(
            () ->
                service.create(
                    new GoldenSetImportService.CreateRequest(
                        id, id, "XML", List.of(mapper.createObjectNode()), id, id)))
        .satisfies(
            error -> {
              assertCoded(error, "VALIDATION_ERROR", HttpStatus.UNPROCESSABLE_ENTITY);
              assertThat(((CodedException) error).errors())
                  .containsExactly(
                      Map.of(
                          "field", "format",
                          "code", "VALIDATION_INVALID_VALUE",
                          "params", Map.of("allowed", List.of("JSON", "CSV"))));
            })
        .hasMessage("Formato de importación inválido");
    assertThatThrownBy(
            () ->
                service.create(
                    new GoldenSetImportService.CreateRequest(id, id, "JSON", List.of(), id, id)))
        .satisfies(error -> assertFieldRequired(error, "rows"))
        .hasMessage("El lote debe tener filas");
  }

  @Test
  void rejectsCommitWhenTheBatchIsNotReady() {
    var imports = mock(GoldenSetImportPort.class);
    var service = new GoldenSetImportService(imports, mapper);
    when(imports.claimReady(any(), any())).thenReturn(Optional.empty());
    assertThatThrownBy(() -> service.commit(UUID.randomUUID(), UUID.randomUUID()))
        .satisfies(error -> assertCoded(error, "LLM_IMPORT_BATCH_NOT_READY", HttpStatus.CONFLICT))
        .hasMessage("El lote debe estar READY y todas sus filas deben ser válidas");
  }

  @Test
  void rejectsNullRows() {
    var imports = mock(GoldenSetImportPort.class);
    var service = new GoldenSetImportService(imports, mapper);
    assertThatThrownBy(
            () ->
                service.create(
                    new GoldenSetImportService.CreateRequest(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        "JSON",
                        null,
                        UUID.randomUUID(),
                        UUID.randomUUID())))
        .satisfies(error -> assertFieldRequired(error, "rows"))
        .hasMessage("El lote debe tener filas");
  }

  @Test
  void replacesRowForBatch() {
    var imports = mock(GoldenSetImportPort.class);
    var service = new GoldenSetImportService(imports, mapper);
    UUID course = UUID.randomUUID(), batch = UUID.randomUUID();
    var payload = mapper.createObjectNode().put("author", "Nuevo");
    when(imports.replaceRow(course, batch, 3, payload)).thenReturn(true);
    service.replaceRow(course, batch, 3, payload);
    verify(imports).replaceRow(course, batch, 3, payload);
  }

  @Test
  void rejectsRowReplacementWhenRowCannotBeEdited() {
    var imports = mock(GoldenSetImportPort.class);
    var service = new GoldenSetImportService(imports, mapper);
    when(imports.replaceRow(any(), any(), any(Integer.class), any())).thenReturn(false);
    assertThatThrownBy(
            () ->
                service.replaceRow(
                    UUID.randomUUID(), UUID.randomUUID(), 1, mapper.createObjectNode()))
        .satisfies(error -> assertCoded(error, "LLM_IMPORT_ROW_NOT_EDITABLE", HttpStatus.CONFLICT))
        .hasMessage("La fila no puede modificarse");
  }

  @Test
  void rejectsValidationWhenBatchIsTaken() {
    var imports = mock(GoldenSetImportPort.class);
    var service = new GoldenSetImportService(imports, mapper);
    when(imports.beginValidation(any(), any())).thenReturn(false);
    assertThatThrownBy(() -> service.validate(UUID.randomUUID(), UUID.randomUUID()))
        .satisfies(
            error -> assertCoded(error, "LLM_IMPORT_BATCH_NOT_VALIDATABLE", HttpStatus.CONFLICT))
        .hasMessage("El lote no puede validarse");
  }

  @Test
  void flagsMalformedJsonRows() {
    assertInvalid("not-json", "[\"invalid-json\"]");
  }

  @Test
  void flagsTranscriptWithoutArrayShape() {
    ObjectNode row = validRow().put("transcript", "texto");
    assertInvalid(row, "[\"transcript\"]");
  }

  @Test
  void flagsUnknownTranscriptRole() {
    ObjectNode row = validRow();
    ((ObjectNode) ((ArrayNode) row.get("transcript")).get(0)).put("role", "TEACHER");
    assertInvalid(row, "[\"transcript\"]");
  }

  @Test
  void flagsBlankTranscriptContent() {
    ObjectNode row = validRow();
    ((ObjectNode) ((ArrayNode) row.get("transcript")).get(0)).put("content", "");
    assertInvalid(row, "[\"transcript\"]");
  }

  @Test
  void flagsMissingChallengeContextObject() {
    ObjectNode row = validRow().put("challengeContext", "contexto");
    assertInvalid(row, "[\"context-or-author\"]");
  }

  @Test
  void flagsBlankStatement() {
    ObjectNode row = validRow();
    row.putObject("challengeContext").put("statement", "");
    assertInvalid(row, "[\"context-or-author\"]");
  }

  @Test
  void flagsBlankAuthor() {
    ObjectNode row = validRow().put("author", "");
    assertInvalid(row, "[\"context-or-author\"]");
  }

  @Test
  void flagsOutOfRangeReferenceScores() {
    ObjectNode row = validRow();
    ((ObjectNode) row.get("referenceScores")).put("AUTONOMY", 150);
    assertInvalid(row, "[\"referenceScores\"]");
  }

  @Test
  void flagsNonNumericReferenceScores() {
    ObjectNode row = validRow();
    ((ObjectNode) row.get("referenceScores")).put("AUTONOMY", "alto");
    assertInvalid(row, "[\"referenceScores\"]");
  }

  private void assertInvalid(ObjectNode payload, String errors) {
    var imports = mock(GoldenSetImportPort.class);
    var service = new GoldenSetImportService(imports, mapper);
    UUID course = UUID.randomUUID(), batch = UUID.randomUUID();
    when(imports.beginValidation(course, batch)).thenReturn(true);
    when(imports.rows(course, batch)).thenReturn(List.of(new ImportRow(1, payload.toString())));
    var result = service.validate(course, batch);
    assertThat(result.state()).isEqualTo("FAILED");
    verify(imports).rowResult(eq(batch), eq(1), eq(false), eq(errors));
    verify(imports).finishValidation(batch, false);
  }

  private void assertInvalid(String payload, String errors) {
    var imports = mock(GoldenSetImportPort.class);
    var service = new GoldenSetImportService(imports, mapper);
    UUID course = UUID.randomUUID(), batch = UUID.randomUUID();
    when(imports.beginValidation(course, batch)).thenReturn(true);
    when(imports.rows(course, batch)).thenReturn(List.of(new ImportRow(1, payload)));
    var result = service.validate(course, batch);
    assertThat(result.state()).isEqualTo("FAILED");
    verify(imports).rowResult(eq(batch), eq(1), eq(false), eq(errors));
    verify(imports).finishValidation(batch, false);
  }

  private ObjectNode validRow() {
    ObjectNode row = mapper.createObjectNode();
    ArrayNode transcript = row.putArray("transcript");
    transcript.addObject().put("role", "STUDENT").put("content", "Duda sobre arrays");
    transcript.addObject().put("role", "TUTOR").put("content", "Revisá los índices");
    row.putObject("challengeContext").put("statement", "Manejo de arrays");
    row.put("author", "Docente Gómez");
    ObjectNode scores = row.putObject("referenceScores");
    scores
        .put("AUTONOMY", 80)
        .put("CLARITY", 85)
        .put("PROGRESSION", 90)
        .put("COMPLIANCE", 100)
        .put("EFFICIENCY", 75);
    return row;
  }
}
