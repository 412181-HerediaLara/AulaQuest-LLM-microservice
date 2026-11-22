package ar.edu.utn.frc.tup.piv.llm.application.service;

import static ar.edu.utn.frc.tup.piv.llm.application.service.CodedAssertions.assertCoded;
import static ar.edu.utn.frc.tup.piv.llm.application.service.CodedAssertions.assertFieldRequired;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CourseGoldenSetRepository;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.CourseGoldenSetVersion;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetCaseDetail;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetCaseInput;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetCaseSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetDetail;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;

class CourseGoldenSetServiceCoverageTest {
  private final ObjectMapper mapper = new ObjectMapper();
  private final CallerIdentity actor = new CallerIdentity("gateway", UUID.randomUUID(), null, null);

  @Test
  void returnsBatchDetailsInRequestedOrderAndRejectsMissingVersions() {
    var repository = mock(CourseGoldenSetRepository.class);
    var service = new CourseGoldenSetService(repository);
    UUID course = UUID.randomUUID(), first = UUID.randomUUID(), second = UUID.randomUUID();
    var firstDetail = new GoldenSetDetail(first, UUID.randomUUID(), "A", 1, "PUBLISHED", null, List.of());
    var secondDetail = new GoldenSetDetail(second, UUID.randomUUID(), "B", 1, "PUBLISHED", null, List.of());
    when(repository.findDetails(course, List.of(second, first)))
        .thenReturn(List.of(secondDetail, firstDetail));

    assertThat(service.getDetails(course, List.of(second, first)))
        .containsExactly(secondDetail, firstDetail);
    when(repository.findDetails(course, List.of(first, second))).thenReturn(List.of(firstDetail));
    assertThatThrownBy(() -> service.getDetails(course, List.of(first, second)))
        .isInstanceOf(ResourceNotFoundException.class);
  }

  @Test
  void rejectsInvalidBatchSizesAndUnpublishedVersions() {
    var repository = mock(CourseGoldenSetRepository.class);
    var service = new CourseGoldenSetService(repository);
    UUID course = UUID.randomUUID(), version = UUID.randomUUID();
    assertThatThrownBy(() -> service.getDetails(course, List.of()))
        .satisfies(error -> assertVersionIdsOutOfRange(error))
        .hasMessage("versionIds debe contener entre 1 y 100 versiones");
    var tooMany = java.util.stream.Stream.generate(UUID::randomUUID).limit(101).toList();
    assertThatThrownBy(() -> service.getDetails(course, tooMany))
        .satisfies(error -> assertVersionIdsOutOfRange(error));
    assertThatThrownBy(() -> service.getDetails(course, null))
        .satisfies(error -> assertVersionIdsOutOfRange(error));
    var draft = new GoldenSetDetail(version, UUID.randomUUID(), "A", 1, "DRAFT", null, List.of());
    when(repository.findDetails(course, List.of(version))).thenReturn(List.of(draft));
    assertThatThrownBy(() -> service.getDetails(course, List.of(version)))
        .isInstanceOf(CodedException.class);
  }

  @Test
  void rejectsDuplicatedVersionIds() {
    var service = new CourseGoldenSetService(mock(CourseGoldenSetRepository.class));
    UUID course = UUID.randomUUID(), version = UUID.randomUUID();
    assertThatThrownBy(() -> service.getDetails(course, List.of(version, version)))
        .satisfies(
            error -> {
              assertCoded(error, "VALIDATION_ERROR", HttpStatus.UNPROCESSABLE_ENTITY);
              assertThat(((CodedException) error).errors())
                  .containsExactly(
                      Map.of("field", "versionIds", "code", "VALIDATION_DUPLICATE", "params", Map.of()));
            })
        .hasMessage("versionIds no debe contener valores duplicados");
  }

  private static void assertVersionIdsOutOfRange(Throwable error) {
    assertCoded(error, "VALIDATION_ERROR", HttpStatus.UNPROCESSABLE_ENTITY);
    assertThat(((CodedException) error).errors())
        .containsExactly(
            Map.of(
                "field", "versionIds",
                "code", "VALIDATION_OUT_OF_RANGE",
                "params", Map.of("min", 1, "max", 100)));
  }

  @Test
  void wrapsDuplicateKeyAsExistingGoldenSetError() {
    var repository = mock(CourseGoldenSetRepository.class);
    var service = new CourseGoldenSetService(repository);
    UUID course = UUID.randomUUID(), base = UUID.randomUUID();
    when(repository.copyPublishedPlatformVersion(course, base, actor.delegatedUserId()))
        .thenThrow(new DuplicateKeyException("dup"));
    assertThatThrownBy(() -> service.copyFromPublishedBase(course, base, actor))
        .satisfies(error -> assertCoded(error, "LLM_GOLDEN_SET_ALREADY_EXISTS", HttpStatus.CONFLICT))
        .hasMessage("El curso ya posee un Golden Set")
        .hasCauseInstanceOf(DuplicateKeyException.class);
  }

  @Test
  void copiesPublishedBaseWithDelegatedUser() {
    var repository = mock(CourseGoldenSetRepository.class);
    var service = new CourseGoldenSetService(repository);
    UUID course = UUID.randomUUID(),
        base = UUID.randomUUID(),
        id = UUID.randomUUID(),
        family = UUID.randomUUID();
    var copy = new CourseGoldenSetVersion(id, family, 1, "DRAFT", base);
    when(repository.copyPublishedPlatformVersion(course, base, actor.delegatedUserId()))
        .thenReturn(Optional.of(copy));
    assertThat(service.copyFromPublishedBase(course, base, actor)).isEqualTo(copy);
  }

  @Test
  void rejectsCopyingAProtectedOrMissingBase() {
    var repository = mock(CourseGoldenSetRepository.class);
    var service = new CourseGoldenSetService(repository);
    UUID course = UUID.randomUUID(), base = UUID.randomUUID();
    when(repository.copyPublishedPlatformVersion(course, base, actor.delegatedUserId()))
        .thenReturn(Optional.empty());
    assertThatThrownBy(() -> service.copyFromPublishedBase(course, base, actor))
        .satisfies(
            error -> assertCoded(error, "LLM_GOLDEN_SET_BASE_NOT_PUBLISHED", HttpStatus.CONFLICT))
        .hasMessage("La versión base no existe o no está publicada");
  }

  @Test
  void addsCaseWithoutActorKeepsOriginalAuthor() throws Exception {
    var repository = mock(CourseGoldenSetRepository.class);
    var service = new CourseGoldenSetService(repository);
    UUID course = UUID.randomUUID(), version = UUID.randomUUID();
    var created = new GoldenSetCaseSummary(UUID.randomUUID(), 0, "Docente", "DRAFT");
    when(repository.countCases(version)).thenReturn(1);
    when(repository.addDraftCase(eq(course), eq(version), any(GoldenSetCaseInput.class)))
        .thenReturn(Optional.of(created));
    assertThat(service.addCase(course, version, validInput())).isEqualTo(created);
    var captor = org.mockito.ArgumentCaptor.forClass(GoldenSetCaseInput.class);
    verify(repository).addDraftCase(eq(course), eq(version), captor.capture());
    assertThat(captor.getValue().author()).isEqualTo("Docente");
  }

  @Test
  void rejectsBlankDraftNames() {
    var repository = mock(CourseGoldenSetRepository.class);
    var service = new CourseGoldenSetService(repository);
    UUID course = UUID.randomUUID();
    assertThatThrownBy(() -> service.createDraft(course, "  ", actor))
        .satisfies(error -> assertFieldRequired(error, "name"))
        .hasMessage("El Golden Set debe tener un nombre");
    assertThatThrownBy(() -> service.createDraft(course, null, actor))
        .satisfies(error -> assertFieldRequired(error, "name"));
    verify(repository, never()).createDraft(any(), any(), any());
  }

  @Test
  void createsDraftWithTrimmedName() {
    var repository = mock(CourseGoldenSetRepository.class);
    var service = new CourseGoldenSetService(repository);
    UUID course = UUID.randomUUID(), id = UUID.randomUUID(), family = UUID.randomUUID();
    var created = new CourseGoldenSetVersion(id, family, 1, "DRAFT", null);
    when(repository.createDraft(course, "Golden", actor.delegatedUserId())).thenReturn(created);
    assertThat(service.createDraft(course, " Golden ", actor)).isEqualTo(created);
  }

  @Test
  void rejectsMoreThanTwelveCases() throws Exception {
    var repository = mock(CourseGoldenSetRepository.class);
    var service = new CourseGoldenSetService(repository);
    UUID course = UUID.randomUUID(), version = UUID.randomUUID();
    when(repository.countCases(version)).thenReturn(12);
    assertThatThrownBy(() -> service.addCase(course, version, validInput(), actor))
        .isInstanceOf(CourseGoldenSetService.GoldenSetSizeException.class)
        .hasMessage("Un Golden Set admite como máximo doce casos");
    verify(repository, never()).addDraftCase(any(), any(), any());
  }

  @Test
  void overwritesAuthorWithDelegatedUserAndAnonymizesMetadata() throws Exception {
    var repository = mock(CourseGoldenSetRepository.class);
    var service = new CourseGoldenSetService(repository);
    UUID course = UUID.randomUUID(), version = UUID.randomUUID();
    var input =
        new GoldenSetCaseInput(
            mapper.readTree("[]"),
            mapper.createObjectNode(),
            mapper.createObjectNode().put("studentId", "s-1"),
            "Docente",
            mapper.readTree(
                "{\"AUTONOMY\":80,\"CLARITY\":80,\"PROGRESSION\":80,\"COMPLIANCE\":80,\"EFFICIENCY\":80}"),
            mapper.createObjectNode());
    var created =
        new GoldenSetCaseSummary(UUID.randomUUID(), 0, actor.delegatedUserId().toString(), "DRAFT");
    when(repository.countCases(version)).thenReturn(0);
    when(repository.addDraftCase(eq(course), eq(version), any(GoldenSetCaseInput.class)))
        .thenReturn(Optional.of(created));
    assertThat(service.addCase(course, version, input, actor)).isEqualTo(created);
    var captor = org.mockito.ArgumentCaptor.forClass(GoldenSetCaseInput.class);
    verify(repository).addDraftCase(eq(course), eq(version), captor.capture());
    assertThat(captor.getValue().author()).isEqualTo(actor.delegatedUserId().toString());
    assertThat(captor.getValue().metadata().has("studentId")).isFalse();
  }

  @Test
  void rejectsPublishWithWrongCaseCounts() throws Exception {
    var repository = mock(CourseGoldenSetRepository.class);
    var service = new CourseGoldenSetService(repository);
    UUID course = UUID.randomUUID(), version = UUID.randomUUID();
    when(repository.countCases(version)).thenReturn(2);
    assertThatThrownBy(() -> service.publish(course, version, actor))
        .isInstanceOf(CourseGoldenSetService.GoldenSetSizeException.class)
        .hasMessage("Para publicar el Golden Set necesitás entre tres y doce casos");
    when(repository.countCases(version)).thenReturn(13);
    assertThatThrownBy(() -> service.publish(course, version, actor))
        .isInstanceOf(CourseGoldenSetService.GoldenSetSizeException.class);
  }

  @Test
  void rejectsPublishWhenDetailIsMissing() {
    var repository = mock(CourseGoldenSetRepository.class);
    var service = new CourseGoldenSetService(repository);
    UUID course = UUID.randomUUID(), version = UUID.randomUUID();
    when(repository.countCases(version)).thenReturn(3);
    when(repository.findDetail(course, version)).thenReturn(Optional.empty());
    assertThatThrownBy(() -> service.publish(course, version, actor))
        .isInstanceOf(ResourceNotFoundException.class)
        .hasMessage("El Golden Set no existe");
  }

  @Test
  void publishForCalibrationPublishesWithoutExpiringTheActiveCalibration() {
    var repository = mock(CourseGoldenSetRepository.class);
    var audit = mock(ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AuditRepository.class);
    var expirations = mock(CalibrationExpirationService.class);
    var service = new CourseGoldenSetService(repository, audit, expirations);
    UUID course = UUID.randomUUID(), version = UUID.randomUUID(), family = UUID.randomUUID();
    var detail = new GoldenSetDetail(version, family, "name", 1, "DRAFT", null, List.of());
    when(repository.countCases(version)).thenReturn(3);
    when(repository.findDetail(course, version)).thenReturn(Optional.of(detail));
    when(repository.publishDraft(course, version)).thenReturn(true);

    service.publishForCalibration(course, version, actor);

    verify(expirations, org.mockito.Mockito.never()).expireByGoldenSet(any());
    verify(repository).publishDraft(course, version);
    verify(audit)
        .record(
            eq("golden_set.published"), eq("golden-set-version"), eq(version), eq(actor), any());
    // Después del lanzamiento, una publicación normal tampoco expira: solo avisa.
    when(expirations.goldenSetPublished(family))
        .thenReturn(new CalibrationExpirationService.RecalibrationNotice(true));
    var notice = service.publish(course, version, actor);
    assertThat(notice.required()).isTrue();
    verify(expirations, org.mockito.Mockito.never()).expireByGoldenSet(any());
    verify(expirations).goldenSetPublished(family);
  }

  @Test
  void publishesWithAuditAndExpirationCollaborators() {
    var repository = mock(CourseGoldenSetRepository.class);
    var audit = mock(ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AuditRepository.class);
    var expirations = mock(CalibrationExpirationService.class);
    var service = new CourseGoldenSetService(repository, audit, expirations);
    UUID course = UUID.randomUUID(), version = UUID.randomUUID(), family = UUID.randomUUID();
    var detail = new GoldenSetDetail(version, family, "name", 1, "DRAFT", null, List.of());
    when(repository.countCases(version)).thenReturn(3);
    when(repository.findDetail(course, version)).thenReturn(Optional.of(detail));
    when(repository.publishDraft(course, version)).thenReturn(true);
    service.publish(course, version, actor);
    verify(expirations, org.mockito.Mockito.never()).expireByGoldenSet(any());
    verify(expirations).goldenSetPublished(family);
    verify(audit)
        .record(
            eq("golden_set.published"), eq("golden-set-version"), eq(version), eq(actor), any());
  }

  @Test
  void rejectsPublishWhenDraftNoLongerExists() {
    var repository = mock(CourseGoldenSetRepository.class);
    var service = new CourseGoldenSetService(repository);
    UUID course = UUID.randomUUID(), version = UUID.randomUUID();
    var detail =
        new GoldenSetDetail(version, UUID.randomUUID(), "name", 1, "DRAFT", null, List.of());
    when(repository.countCases(version)).thenReturn(3);
    when(repository.findDetail(course, version)).thenReturn(Optional.of(detail));
    when(repository.publishDraft(course, version)).thenReturn(false);
    assertThatThrownBy(() -> service.publish(course, version, actor))
        .satisfies(error -> assertNotDraft(error))
        .hasMessage("El Golden Set no existe en el curso o ya no es un borrador");
  }

  @Test
  void publishesWithoutExpirationOrAuditCollaborators() {
    var repository = mock(CourseGoldenSetRepository.class);
    var service = new CourseGoldenSetService(repository);
    UUID course = UUID.randomUUID(), version = UUID.randomUUID();
    var detail =
        new GoldenSetDetail(version, UUID.randomUUID(), "name", 1, "DRAFT", null, List.of());
    when(repository.countCases(version)).thenReturn(3);
    when(repository.findDetail(course, version)).thenReturn(Optional.of(detail));
    when(repository.publishDraft(course, version)).thenReturn(true);
    service.publish(course, version, actor);
    verify(repository).publishDraft(course, version);
  }

  @Test
  void returnsExistingDetailAndRejectsMissingOne() {
    var repository = mock(CourseGoldenSetRepository.class);
    var service = new CourseGoldenSetService(repository);
    UUID course = UUID.randomUUID(), version = UUID.randomUUID();
    var detail =
        new GoldenSetDetail(version, UUID.randomUUID(), "name", 1, "DRAFT", null, List.of());
    when(repository.findDetail(course, version)).thenReturn(Optional.of(detail));
    assertThat(service.get(course, version)).isEqualTo(detail);
    when(repository.findDetail(course, version)).thenReturn(Optional.empty());
    assertThatThrownBy(() -> service.get(course, version))
        .isInstanceOf(ResourceNotFoundException.class)
        .hasMessage("El Golden Set no existe en el curso");
  }

  @Test
  void updatesDraftCaseWithDelegatedAuthor() throws Exception {
    var repository = mock(CourseGoldenSetRepository.class);
    var service = new CourseGoldenSetService(repository);
    UUID course = UUID.randomUUID(), version = UUID.randomUUID(), caseId = UUID.randomUUID();
    var input = validInput();
    var updated = new GoldenSetCaseSummary(caseId, 1, actor.delegatedUserId().toString(), "DRAFT");
    when(repository.updateDraftCase(
            eq(course), eq(version), eq(caseId), any(GoldenSetCaseInput.class)))
        .thenReturn(Optional.of(updated));
    assertThat(service.updateCase(course, version, caseId, input, actor)).isEqualTo(updated);
    var captor = org.mockito.ArgumentCaptor.forClass(GoldenSetCaseInput.class);
    verify(repository).updateDraftCase(eq(course), eq(version), eq(caseId), captor.capture());
    assertThat(captor.getValue().author()).isEqualTo(actor.delegatedUserId().toString());
  }

  @Test
  void rejectsInvalidScoresOnUpdate() throws Exception {
    var repository = mock(CourseGoldenSetRepository.class);
    var service = new CourseGoldenSetService(repository);
    UUID course = UUID.randomUUID(), version = UUID.randomUUID();
    var invalid =
        new GoldenSetCaseInput(
            mapper.readTree("[]"),
            mapper.createObjectNode(),
            mapper.createObjectNode(),
            "Docente",
            mapper.readTree(
                "{\"AUTONOMY\":\"alto\",\"CLARITY\":80,\"PROGRESSION\":80,\"COMPLIANCE\":80,\"EFFICIENCY\":80}"),
            mapper.createObjectNode());
    assertThatThrownBy(() -> service.updateCase(course, version, UUID.randomUUID(), invalid, actor))
        .isInstanceOf(CourseGoldenSetService.InvalidReferenceScoresException.class)
        .hasMessage("El puntaje de referencia \"AUTONOMY\" es obligatorio y debe estar entre 0 y 100");
    verify(repository, never()).updateDraftCase(any(), any(), any(), any());
  }

  @Test
  void rejectsUpdatingNonDraftCase() throws Exception {
    var repository = mock(CourseGoldenSetRepository.class);
    var service = new CourseGoldenSetService(repository);
    UUID course = UUID.randomUUID(), version = UUID.randomUUID();
    when(repository.updateDraftCase(course, version, version, validInput()))
        .thenReturn(Optional.empty());
    assertThatThrownBy(() -> service.updateCase(course, version, version, validInput(), actor))
        .satisfies(error -> assertNotDraft(error))
        .hasMessage("El caso sólo puede editarse en un Golden Set borrador del curso");
  }

  @Test
  void rejectsAddingOrDeletingCasesOutsideACourseDraft() throws Exception {
    var repository = mock(CourseGoldenSetRepository.class);
    var service = new CourseGoldenSetService(repository);
    UUID course = UUID.randomUUID(), version = UUID.randomUUID(), caseId = UUID.randomUUID();
    when(repository.addDraftCase(eq(course), eq(version), any(GoldenSetCaseInput.class)))
        .thenReturn(Optional.empty());
    when(repository.deleteDraftCase(course, version, caseId)).thenReturn(false);
    assertThatThrownBy(() -> service.addCase(course, version, validInput(), actor))
        .satisfies(error -> assertNotDraft(error))
        .hasMessage("El caso sólo puede crearse en un Golden Set borrador del curso");
    assertThatThrownBy(() -> service.deleteCase(course, version, caseId, actor))
        .satisfies(error -> assertNotDraft(error))
        .hasMessage("El caso sólo puede quitarse de un Golden Set borrador del curso");
  }

  private static void assertNotDraft(Throwable error) {
    assertCoded(
        error, "LLM_RESOURCE_NOT_DRAFT", HttpStatus.CONFLICT, Map.of("resourceType", "goldenSet"));
  }

  @Test
  void rejectsDeletingAGoldenSetThatIsInUse() {
    var repository = mock(CourseGoldenSetRepository.class);
    var service = new CourseGoldenSetService(repository);
    UUID course = UUID.randomUUID(), version = UUID.randomUUID();
    when(repository.softDeleteUnusedDraft(course, version, actor.delegatedUserId()))
        .thenReturn(false);
    assertThatThrownBy(() -> service.deleteUnusedDraft(course, version, actor))
        .satisfies(
            error ->
                assertCoded(
                    error,
                    "LLM_RESOURCE_IN_USE",
                    HttpStatus.CONFLICT,
                    Map.of("resourceType", "goldenSet")))
        .hasMessageStartingWith("No se puede eliminar: el Golden Set fue publicado");
  }

  @Test
  void rejectsNextVersionFromNonPublishedSource() {
    var repository = mock(CourseGoldenSetRepository.class);
    var service = new CourseGoldenSetService(repository);
    UUID course = UUID.randomUUID(), version = UUID.randomUUID();
    when(repository.createNextDraft(course, version, actor.delegatedUserId()))
        .thenReturn(Optional.empty());
    assertThatThrownBy(() -> service.createNextVersion(course, version, actor))
        .satisfies(
            error ->
                assertCoded(
                    error,
                    "LLM_VERSION_SOURCE_NOT_PUBLISHED",
                    HttpStatus.CONFLICT,
                    Map.of("resourceType", "goldenSet")))
        .hasMessage("Solo una versión publicada del curso puede originar una nueva versión");
  }

  @Test
  void recordsDeletionAuditWhenAuditIsConfigured() {
    var repository = mock(CourseGoldenSetRepository.class);
    var audit = mock(ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AuditRepository.class);
    var service =
        new CourseGoldenSetService(repository, audit, mock(CalibrationExpirationService.class));
    UUID course = UUID.randomUUID(), version = UUID.randomUUID();
    when(repository.softDeleteUnusedDraft(course, version, actor.delegatedUserId()))
        .thenReturn(true);
    service.deleteUnusedDraft(course, version, actor);
    verify(audit)
        .record(eq("golden_set.deleted"), eq("golden-set-version"), eq(version), eq(actor), any());
  }

  @Test
  void recordsCaseAddedAuditWhenAuditIsConfigured() throws Exception {
    var repository = mock(CourseGoldenSetRepository.class);
    var audit = mock(ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AuditRepository.class);
    var service =
        new CourseGoldenSetService(repository, audit, mock(CalibrationExpirationService.class));
    UUID course = UUID.randomUUID(), version = UUID.randomUUID();
    var created = new GoldenSetCaseSummary(UUID.randomUUID(), 0, "Docente", "DRAFT");
    when(repository.countCases(version)).thenReturn(0);
    when(repository.addDraftCase(eq(course), eq(version), any(GoldenSetCaseInput.class)))
        .thenReturn(Optional.of(created));
    service.addCase(course, version, validInput(), actor);
    verify(audit)
        .record(
            eq("golden_set.case_added"),
            eq("golden-set-case"),
            eq(created.id()),
            eq(actor),
            any());
  }

  @Test
  void recordsCaseUpdatedAuditWhenAuditIsConfigured() throws Exception {
    var repository = mock(CourseGoldenSetRepository.class);
    var audit = mock(ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AuditRepository.class);
    var service =
        new CourseGoldenSetService(repository, audit, mock(CalibrationExpirationService.class));
    UUID course = UUID.randomUUID(), version = UUID.randomUUID(), caseId = UUID.randomUUID();
    var updated = new GoldenSetCaseSummary(caseId, 0, actor.delegatedUserId().toString(), "DRAFT");
    when(repository.updateDraftCase(eq(course), eq(version), eq(caseId), any(GoldenSetCaseInput.class)))
        .thenReturn(Optional.of(updated));
    service.updateCase(course, version, caseId, validInput(), actor);
    verify(audit)
        .record(eq("golden_set.case_updated"), eq("golden-set-case"), eq(caseId), eq(actor), any());
  }

  @Test
  void rejectsMissingScoresOnAddCase() throws Exception {
    var repository = mock(CourseGoldenSetRepository.class);
    var service = new CourseGoldenSetService(repository);
    UUID course = UUID.randomUUID(), version = UUID.randomUUID();
    var missing =
        new GoldenSetCaseInput(
            mapper.readTree("[]"),
            mapper.createObjectNode(),
            mapper.createObjectNode(),
            "Docente",
            null,
            mapper.createObjectNode());
    assertThatThrownBy(() -> service.addCase(course, version, missing, actor))
        .isInstanceOf(CourseGoldenSetService.InvalidReferenceScoresException.class)
        .hasMessage(
            "El puntaje de referencia \"referenceScores\" es obligatorio y debe estar entre 0 y"
                + " 100");
    verify(repository, never()).addDraftCase(any(), any(), any());
  }

  @Test
  void rejectsMissingScoresOnUpdate() throws Exception {
    var repository = mock(CourseGoldenSetRepository.class);
    var service = new CourseGoldenSetService(repository);
    UUID course = UUID.randomUUID(), version = UUID.randomUUID();
    var missing =
        new GoldenSetCaseInput(
            mapper.readTree("[]"),
            mapper.createObjectNode(),
            mapper.createObjectNode(),
            "Docente",
            mapper.nullNode(),
            mapper.createObjectNode());
    assertThatThrownBy(
            () -> service.updateCase(course, version, UUID.randomUUID(), missing, actor))
        .isInstanceOf(CourseGoldenSetService.InvalidReferenceScoresException.class);
    verify(repository, never()).updateDraftCase(any(), any(), any(), any());
  }

  @Test
  void recordsDraftCreatedAuditWhenAuditIsConfigured() {
    var repository = mock(CourseGoldenSetRepository.class);
    var audit = mock(ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AuditRepository.class);
    var service =
        new CourseGoldenSetService(repository, audit, mock(CalibrationExpirationService.class));
    UUID course = UUID.randomUUID(), id = UUID.randomUUID(), family = UUID.randomUUID();
    var created = new CourseGoldenSetVersion(id, family, 1, "DRAFT", null);
    when(repository.createDraft(course, "Golden", actor.delegatedUserId())).thenReturn(created);
    service.createDraft(course, "Golden", actor);
    verify(audit)
        .record(eq("golden_set.draft_created"), eq("golden-set-version"), eq(id), eq(actor), any());
  }

  @Test
  void recordsCopyFromBaseAuditWhenAuditIsConfigured() {
    var repository = mock(CourseGoldenSetRepository.class);
    var audit = mock(ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AuditRepository.class);
    var service =
        new CourseGoldenSetService(repository, audit, mock(CalibrationExpirationService.class));
    UUID course = UUID.randomUUID(),
        base = UUID.randomUUID(),
        id = UUID.randomUUID(),
        family = UUID.randomUUID();
    var copy = new CourseGoldenSetVersion(id, family, 1, "DRAFT", base);
    when(repository.copyPublishedPlatformVersion(course, base, actor.delegatedUserId()))
        .thenReturn(Optional.of(copy));
    service.copyFromPublishedBase(course, base, actor);
    verify(audit)
        .record(
            eq("golden_set.copied_from_base"), eq("golden-set-version"), eq(id), eq(actor), any());
  }

  @Test
  void recordsNextVersionAuditWhenAuditIsConfigured() {
    var repository = mock(CourseGoldenSetRepository.class);
    var audit = mock(ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AuditRepository.class);
    var service =
        new CourseGoldenSetService(repository, audit, mock(CalibrationExpirationService.class));
    UUID course = UUID.randomUUID(),
        published = UUID.randomUUID(),
        id = UUID.randomUUID(),
        family = UUID.randomUUID();
    var created = new CourseGoldenSetVersion(id, family, 2, "DRAFT", published);
    when(repository.createNextDraft(course, published, actor.delegatedUserId()))
        .thenReturn(Optional.of(created));
    service.createNextVersion(course, published, actor);
    verify(audit)
        .record(
            eq("golden_set.next_version_created"),
            eq("golden-set-version"),
            eq(id),
            eq(actor),
            any());
  }

  @Test
  void goldenSetSizeExceptionCarriesItsMessage() {
    assertThat(new CourseGoldenSetService.GoldenSetSizeException("por tamaño").getMessage())
        .isEqualTo("por tamaño");
  }

  @Test
  void instantiateCaseDetailRecord() throws Exception {
    var detail =
        new GoldenSetCaseDetail(
            UUID.randomUUID(), mapper.readTree("[]"), mapper.readTree("{}"), mapper.readTree("{}"));
    assertThat(detail.transcript().isArray()).isTrue();
  }

  private GoldenSetCaseInput validInput() throws Exception {
    return new GoldenSetCaseInput(
        mapper.readTree("[]"),
        mapper.createObjectNode(),
        mapper.createObjectNode(),
        "Docente",
        mapper.readTree(
            "{\"AUTONOMY\":80,\"CLARITY\":80,\"PROGRESSION\":80,\"COMPLIANCE\":80,\"EFFICIENCY\":80}"),
        mapper.createObjectNode());
  }

  @Test
  void aGoldenSetDerivedForAPackAcceptsOnlyThePackKeysEvenIfInstitutional() throws Exception {
    var repository = mock(CourseGoldenSetRepository.class);
    var service = new CourseGoldenSetService(repository);
    UUID course = UUID.randomUUID(), version = UUID.randomUUID();
    when(repository.findVersion(course, version))
        .thenReturn(Optional.of(new CourseGoldenSetVersion(version, UUID.randomUUID(), 2, "DRAFT",
            null, UUID.randomUUID(), List.of("AUTONOMY", "CLARITY", "COMPLIANCE"))));
    var summary = new GoldenSetCaseSummary(UUID.randomUUID(), 1, "Docente", "DRAFT");
    when(repository.addDraftCase(eq(course), eq(version), any())).thenReturn(Optional.of(summary));

    assertThat(service.addCase(course, version, packKeysInput(), actor)).isEqualTo(summary);
  }

  @Test
  void aGoldenSetWithoutPackStillNeedsTheFiveInstitutionalKeys() throws Exception {
    var repository = mock(CourseGoldenSetRepository.class);
    var service = new CourseGoldenSetService(repository);
    UUID course = UUID.randomUUID(), version = UUID.randomUUID();
    when(repository.findVersion(course, version)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.updateCase(course, version, UUID.randomUUID(),
            packKeysInput(), actor))
        .isInstanceOf(CourseGoldenSetService.InvalidReferenceScoresException.class);
    verify(repository, never()).updateDraftCase(any(), any(), any(), any());
  }

  @Test
  void aCaseOfADerivedGoldenSetMissingAPackKeyStillNeedsTheFiveInstitutionalKeys()
      throws Exception {
    var repository = mock(CourseGoldenSetRepository.class);
    var service = new CourseGoldenSetService(repository);
    UUID course = UUID.randomUUID(), version = UUID.randomUUID();
    when(repository.findVersion(course, version))
        .thenReturn(Optional.of(new CourseGoldenSetVersion(version, UUID.randomUUID(), 2, "DRAFT",
            null, UUID.randomUUID(), List.of("AUTONOMY", "TESTS"))));

    assertThatThrownBy(() -> service.addCase(course, version, packKeysInput(), actor))
        .isInstanceOf(CourseGoldenSetService.InvalidReferenceScoresException.class);
    verify(repository, never()).addDraftCase(any(), any(), any());
  }

  private GoldenSetCaseInput packKeysInput() throws Exception {
    return new GoldenSetCaseInput(
        mapper.readTree("[]"),
        mapper.createObjectNode(),
        mapper.createObjectNode(),
        "Docente",
        mapper.readTree("{\"AUTONOMY\":80,\"CLARITY\":70,\"COMPLIANCE\":90}"),
        mapper.createObjectNode());
  }
}
