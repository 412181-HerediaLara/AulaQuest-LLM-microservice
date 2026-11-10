package ar.edu.utn.frc.tup.piv.llm.application.service;

import static ar.edu.utn.frc.tup.piv.llm.application.service.CodedAssertions.assertCoded;
import static ar.edu.utn.frc.tup.piv.llm.application.service.CodedAssertions.assertFieldRequired;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RubricVersionManagementPort;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.Anchor;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.Anchors;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.DimensionInput;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.RubricInput;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.RubricVersion;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class RubricTemplateServiceCoverageTest {
  private final RubricVersionManagementPort repository = mock(RubricVersionManagementPort.class);
  private final RubricTemplateService service = new RubricTemplateService(repository);
  private final CallerIdentity actor =
      new CallerIdentity("admin-service", UUID.randomUUID(), null, null);

  @Test
  void listsInstitutionalRubricTemplates() {
    when(repository.listTemplates()).thenReturn(List.of(version("Plantilla")));
    assertThat(service.list()).extracting(RubricVersion::name).containsExactly("Plantilla");
  }

  @Test
  void getsExistingTemplateAndRejectsMissingOne() {
    UUID id = UUID.randomUUID();
    when(repository.findTemplate(id))
        .thenReturn(
            Optional.of(
                new RubricVersion(
                    id, UUID.randomUUID(), 1, "Plantilla", "DRAFT", 1, null, templates())));
    assertThat(service.get(id).id()).isEqualTo(id);
    when(repository.findTemplate(id)).thenReturn(Optional.empty());
    assertThatThrownBy(() -> service.get(id))
        .isInstanceOf(ResourceNotFoundException.class)
        .hasMessage("La plantilla no existe");
  }

  @Test
  void rejectsBlankTemplateNames() {
    assertThatThrownBy(() -> service.create(new RubricInput(null, templates()), actor))
        .hasMessage("La plantilla debe incluir nombre y las cinco dimensiones")
        .satisfies(error -> assertFieldRequired(error, "name"));
    assertThatThrownBy(() -> service.create(new RubricInput("  ", templates()), actor))
        .satisfies(error -> assertFieldRequired(error, "name"));
    verify(repository, never())
        .createTemplateDraft(
            org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
  }

  @Test
  void rejectsMalformedTemplateDimensions() {
    assertThatThrownBy(() -> service.create(new RubricInput("Plantilla", null), actor))
        .hasMessage("La plantilla debe incluir nombre y las cinco dimensiones")
        .satisfies(error -> assertCoded(
            error, "LLM_RUBRIC_DIMENSIONS_INVALID", HttpStatus.UNPROCESSABLE_ENTITY, Map.of("expected", 5)));
    assertThatThrownBy(
            () -> service.create(new RubricInput("Plantilla", templates().subList(0, 4)), actor))
        .satisfies(error -> assertCoded(
            error, "LLM_RUBRIC_DIMENSIONS_INVALID", HttpStatus.UNPROCESSABLE_ENTITY, Map.of("expected", 5)));
  }

  @Test
  void createsTemplateDraft() {
    var input = new RubricInput("Plantilla Institucional", templates());
    when(repository.createTemplateDraft(input, actor.delegatedUserId()))
        .thenReturn(version("Plantilla Institucional"));
    assertThat(service.create(input, actor).name()).isEqualTo("Plantilla Institucional");
    verify(repository).createTemplateDraft(input, actor.delegatedUserId());
  }

  @Test
  void updatesTemplateRevision() {
    UUID id = UUID.randomUUID();
    when(repository.advanceTemplateRevision(id, 3)).thenReturn(true);
    when(repository.findTemplate(id)).thenReturn(Optional.of(version("Plantilla")));
    var input = new RubricInput("  Plantilla Actualizada  ", templates());
    var updated = service.update(id, 3, input);
    assertThat(updated.name()).isEqualTo("Plantilla");
    verify(repository).updateTemplateVersionName(id, "Plantilla Actualizada");
    verify(repository).replaceDimensions(id, templates());
  }

  @Test
  void rejectsUpdateWhenStale() {
    when(repository.advanceTemplateRevision(
            org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyLong()))
        .thenReturn(false);
    assertThatThrownBy(
            () -> service.update(UUID.randomUUID(), 3, new RubricInput("Plantilla", templates())))
        .isInstanceOf(RubricDraftService.OptimisticLockException.class)
        .hasMessage("El borrador cambió; recargá antes de guardar");
  }

  @Test
  void rejectsMissingTemplateAfterRevisionAdvance() {
    UUID id = UUID.randomUUID();
    when(repository.advanceTemplateRevision(id, 3)).thenReturn(true);
    when(repository.findTemplate(id)).thenReturn(Optional.empty());
    assertThatThrownBy(() -> service.update(id, 3, new RubricInput("Plantilla", templates())))
        .isInstanceOf(ResourceNotFoundException.class)
        .hasMessage("La plantilla no existe");
  }

  @Test
  void retiresATemplateThatIsNotInUse() {
    UUID id = UUID.randomUUID();
    when(repository.findTemplate(id)).thenReturn(Optional.of(version("Plantilla", "PUBLISHED")));
    when(repository.retireTemplate(id, actor.delegatedUserId())).thenReturn(true);

    service.retire(id, actor);

    verify(repository).retireTemplate(id, actor.delegatedUserId());
  }

  @Test
  void retiringATemplateThatDoesNotExistIsNotFound() {
    UUID id = UUID.randomUUID();
    when(repository.findTemplate(id)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.retire(id, actor)).isInstanceOf(ResourceNotFoundException.class);
    verify(repository, never()).retireTemplate(any(), any());
  }

  @Test
  void refusesRetiringATemplateInUse() {
    UUID id = UUID.randomUUID();
    when(repository.findTemplate(id)).thenReturn(Optional.of(version("Plantilla", "PUBLISHED")));
    when(repository.retireTemplate(id, actor.delegatedUserId())).thenReturn(false);

    assertThatThrownBy(() -> service.retire(id, actor))
        .satisfies(error -> assertCoded(error, "LLM_RESOURCE_IN_USE", HttpStatus.CONFLICT,
            Map.of("resourceType", "rubricTemplate")));
  }

  @Test
  void refusesPublishingNonDraftTemplates() {
    UUID id = UUID.randomUUID();
    when(repository.findTemplate(id)).thenReturn(Optional.of(version("Plantilla", "PUBLISHED")));
    assertThatThrownBy(() -> service.publish(id))
        .hasMessage("Sólo se publica un borrador")
        .satisfies(error -> assertCoded(
            error,
            "LLM_RESOURCE_NOT_DRAFT",
            HttpStatus.CONFLICT,
            Map.of("resourceType", "rubricTemplate")));
  }

  @Test
  void refusesPublishingMissingTemplate() {
    when(repository.findTemplate(UUID.randomUUID())).thenReturn(Optional.empty());
    assertThatThrownBy(() -> service.publish(UUID.randomUUID()))
        .isInstanceOf(ResourceNotFoundException.class)
        .hasMessage("La plantilla no existe");
  }

  @Test
  void rejectsPublishWhenWeightsDoNotTotalOneHundred() {
    UUID id = UUID.randomUUID();
    var input =
        new RubricInput(
            "Plantilla",
            List.of(
                dimension(Dimension.AUTONOMY, 30),
                dimension(Dimension.CLARITY, 25),
                dimension(Dimension.PROGRESSION, 20),
                dimension(Dimension.COMPLIANCE, 15),
                dimension(Dimension.EFFICIENCY, 5)));
    when(repository.findTemplate(id))
        .thenReturn(
            Optional.of(
                new RubricVersion(
                    id, UUID.randomUUID(), 1, input.name(), "DRAFT", 1, null, input.dimensions())));
    assertThatThrownBy(() -> service.publish(id))
        .hasMessage("Rubric weights must total 100")
        .satisfies(error -> assertCoded(
            error,
            "LLM_RUBRIC_WEIGHTS_INVALID",
            HttpStatus.UNPROCESSABLE_ENTITY,
            Map.of("expectedSum", 100)));
  }

  @Test
  void publishesTemplateDraft() {
    UUID id = UUID.randomUUID();
    when(repository.findTemplate(id)).thenReturn(Optional.of(version("Plantilla", "DRAFT")));
    when(repository.publishTemplateDraft(id)).thenReturn(true);
    service.publish(id);
    verify(repository).publishTemplateDraft(id);
  }

  @Test
  void rejectsPublishWhenTemplateChangedConcurrently() {
    UUID id = UUID.randomUUID();
    when(repository.findTemplate(id)).thenReturn(Optional.of(version("Plantilla", "DRAFT")));
    when(repository.publishTemplateDraft(id)).thenReturn(false);
    assertThatThrownBy(() -> service.publish(id))
        .hasMessage("La plantilla fue modificada durante la publicación")
        .satisfies(error -> assertCoded(
            error,
            "LLM_RESOURCE_MODIFIED_DURING_PUBLISH",
            HttpStatus.CONFLICT,
            Map.of("resourceType", "rubricTemplate")));
  }

  @Test
  void aTemplateOfAnotherOrganizationAnswersNotFoundBeforeVersioning() {
    assertThatThrownBy(() -> service.next(UUID.randomUUID(), actor)).hasMessage("La plantilla no existe");
  }

  private void publishedTemplate(UUID id) {
    when(repository.findTemplate(id)).thenReturn(Optional.of(new RubricVersion(
        id, UUID.randomUUID(), 1, "Plantilla", "PUBLISHED", 1, null, List.of())));
  }

  @Test
  void createsNextTemplateDraft() {
    UUID id = UUID.randomUUID();
    publishedTemplate(id);
    when(repository.createNextTemplateDraft(id, actor.delegatedUserId()))
        .thenReturn(
            Optional.of(
                new RubricVersion(
                    UUID.randomUUID(),
                    UUID.randomUUID(),
                    2,
                    "Plantilla",
                    "DRAFT",
                    1,
                    null,
                    List.of())));
    assertThat(service.next(id, actor).version()).isEqualTo(2);
  }

  @Test
  void rejectsNextVersionWhenTemplateIsNotPublished() {
    UUID id = UUID.randomUUID();
    publishedTemplate(id);
    when(repository.createNextTemplateDraft(id, actor.delegatedUserId()))
        .thenReturn(Optional.empty());
    assertThatThrownBy(() -> service.next(id, actor))
        .hasMessage("Sólo una plantilla publicada puede versionarse")
        .satisfies(error -> assertCoded(
            error,
            "LLM_VERSION_SOURCE_NOT_PUBLISHED",
            HttpStatus.CONFLICT,
            Map.of("resourceType", "rubricTemplate")));
  }

  private RubricVersion version(String name) {
    return version(name, "DRAFT");
  }

  private RubricVersion version(String name, String state) {
    return new RubricVersion(
        UUID.randomUUID(), UUID.randomUUID(), 1, name, state, 1, null, templates());
  }

  private List<DimensionInput> templates() {
    return List.of(
        dimension(Dimension.AUTONOMY, 30),
        dimension(Dimension.CLARITY, 25),
        dimension(Dimension.PROGRESSION, 20),
        dimension(Dimension.COMPLIANCE, 15),
        dimension(Dimension.EFFICIENCY, 10));
  }

  private DimensionInput dimension(Dimension key, int weight) {
    return new DimensionInput(
        key,
        key.name(),
        "criterio",
        new Anchors(
            new Anchor("bajo", 25, "ejemplo"),
            new Anchor("medio", 60, "ejemplo"),
            new Anchor("alto", 90, "ejemplo")),
        BigDecimal.valueOf(weight));
  }
}
