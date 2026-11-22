package ar.edu.utn.frc.tup.piv.llm.application.service;

import static ar.edu.utn.frc.tup.piv.llm.application.service.CodedAssertions.assertCoded;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RubricPublicationAuditPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RubricVersionManagementPort;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.Anchor;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.Anchors;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.DimensionInput;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.RubricVersion;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension;
import ar.edu.utn.frc.tup.piv.llm.domain.RubricValidator.DimensionDefinition;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class RubricPublicationServiceCoverageTest {
  private static final Map<String, Object> ANCHORS_PARAMS = Map.of("dimensionKey", "AUTONOMY");
  private final CallerIdentity actor =
      new CallerIdentity("admin-service", UUID.randomUUID(), null, null);

  @Test
  void refusesPublishWithoutDimensions() {
    var rubrics = mock(RubricVersionManagementPort.class);
    var service =
        new RubricPublicationService(
            rubrics, mock(RubricPublicationAuditPort.class), mock(CalibrationExpirationService.class));
    UUID course = UUID.randomUUID(), version = UUID.randomUUID();
    when(rubrics.dimensionsOfDraft(course, version)).thenReturn(List.of());
    assertThatThrownBy(() -> service.publish(course, version, actor))
        .hasMessage("La rúbrica no existe en el curso o ya no es un borrador")
        .satisfies(error -> assertCoded(
            error, "LLM_RESOURCE_NOT_DRAFT", HttpStatus.CONFLICT, Map.of("resourceType", "rubric")));
  }

  @Test
  void refusesPublishWhenVersionIsMissing() {
    var rubrics = mock(RubricVersionManagementPort.class);
    var service =
        new RubricPublicationService(
            rubrics, mock(RubricPublicationAuditPort.class), mock(CalibrationExpirationService.class));
    UUID course = UUID.randomUUID(), version = UUID.randomUUID();
    when(rubrics.dimensionsOfDraft(course, version)).thenReturn(validDefinitions());
    when(rubrics.find(course, version)).thenReturn(Optional.empty());
    assertThatThrownBy(() -> service.publish(course, version, actor))
        .isInstanceOf(ResourceNotFoundException.class)
        .hasMessage("La rúbrica no existe en el curso");
  }

  @Test
  void publishesDraftWithoutExpiringCalibrationsAndAuditing() {
    var rubrics = mock(RubricVersionManagementPort.class);
    var audit = mock(RubricPublicationAuditPort.class);
    var expirations = mock(CalibrationExpirationService.class);
    var service = new RubricPublicationService(rubrics, audit, expirations);
    UUID course = UUID.randomUUID(), version = UUID.randomUUID(), family = UUID.randomUUID();
    when(rubrics.dimensionsOfDraft(course, version)).thenReturn(validDefinitions());
    when(rubrics.find(course, version)).thenReturn(Optional.of(versionWith(family, version)));
    when(rubrics.publishDraft(course, version)).thenReturn(true);
    when(expirations.rubricPublished(family))
        .thenReturn(new CalibrationExpirationService.RecalibrationNotice(true));
    var notice = service.publish(course, version, actor);
    assertThat(notice.required()).isTrue();
    org.mockito.Mockito.verify(expirations, org.mockito.Mockito.never()).expireByRubric(family);
    org.mockito.Mockito.verify(expirations).rubricPublished(family);
    org.mockito.Mockito.verify(audit)
        .record(
            org.mockito.ArgumentMatchers.eq("rubric.published"),
            org.mockito.ArgumentMatchers.eq("rubric-version"),
            org.mockito.ArgumentMatchers.eq(version),
            org.mockito.ArgumentMatchers.eq(actor),
            org.mockito.ArgumentMatchers.any());
  }

  @Test
  void rejectsPublishWhenDraftChangedConcurrently() {
    var rubrics = mock(RubricVersionManagementPort.class);
    var service =
        new RubricPublicationService(
            rubrics, mock(RubricPublicationAuditPort.class), mock(CalibrationExpirationService.class));
    UUID course = UUID.randomUUID(), version = UUID.randomUUID(), family = UUID.randomUUID();
    when(rubrics.dimensionsOfDraft(course, version)).thenReturn(validDefinitions());
    when(rubrics.find(course, version)).thenReturn(Optional.of(versionWith(family, version)));
    when(rubrics.publishDraft(course, version)).thenReturn(false);
    assertThatThrownBy(() -> service.publish(course, version, actor))
        .hasMessage("La rúbrica fue modificada mientras se publicaba")
        .satisfies(error -> assertCoded(
            error,
            "LLM_RESOURCE_MODIFIED_DURING_PUBLISH",
            HttpStatus.CONFLICT,
            Map.of("resourceType", "rubric")));
  }

  @Test
  void answersCodedWeightsInvalidWhenTheDraftWeightsDoNotTotalOneHundred() {
    var rubrics = mock(RubricVersionManagementPort.class);
    var service =
        new RubricPublicationService(
            rubrics, mock(RubricPublicationAuditPort.class), mock(CalibrationExpirationService.class));
    UUID course = UUID.randomUUID(), version = UUID.randomUUID();
    when(rubrics.dimensionsOfDraft(course, version))
        .thenReturn(
            List.of(
                def(Dimension.AUTONOMY, 30),
                def(Dimension.CLARITY, 25),
                def(Dimension.PROGRESSION, 20),
                def(Dimension.COMPLIANCE, 15),
                def(Dimension.EFFICIENCY, 9)));
    assertThatThrownBy(() -> service.publish(course, version, actor))
        .satisfies(error -> assertCoded(
            error,
            "LLM_RUBRIC_WEIGHTS_INVALID",
            HttpStatus.UNPROCESSABLE_ENTITY,
            Map.of("expectedSum", 100)));
  }

  @Test
  void requiresAnchorsForEveryDimension() {
    assertThatThrownBy(() -> RubricPublicationService.validateAnchors(List.of(dimensionWith(null))))
        .satisfies(error -> assertCoded(error, "LLM_RUBRIC_ANCHORS_INVALID", HttpStatus.UNPROCESSABLE_ENTITY, ANCHORS_PARAMS))
        .hasMessage("Cada dimensión debe definir anclas baja, media y alta completas");
  }

  @Test
  void rejectsMissingLowAnchor() {
    assertThatThrownBy(
            () ->
                RubricPublicationService.validateAnchors(
                    List.of(dimensionWith(anchs(null, med(), high())))))
        .satisfies(error -> assertCoded(error, "LLM_RUBRIC_ANCHORS_INVALID", HttpStatus.UNPROCESSABLE_ENTITY, ANCHORS_PARAMS));
  }

  @Test
  void rejectsAnchorWithoutBehavior() {
    assertThatThrownBy(
            () ->
                RubricPublicationService.validateAnchors(
                    List.of(dimensionWith(anchs(new Anchor(null, 25, "ejemplo"), med(), high())))))
        .satisfies(error -> assertCoded(error, "LLM_RUBRIC_ANCHORS_INVALID", HttpStatus.UNPROCESSABLE_ENTITY, ANCHORS_PARAMS));
  }

  @Test
  void rejectsAnchorWithBlankBehavior() {
    assertThatThrownBy(
            () ->
                RubricPublicationService.validateAnchors(
                    List.of(dimensionWith(anchs(new Anchor(" ", 25, "ejemplo"), med(), high())))))
        .satisfies(error -> assertCoded(error, "LLM_RUBRIC_ANCHORS_INVALID", HttpStatus.UNPROCESSABLE_ENTITY, ANCHORS_PARAMS));
  }

  @Test
  void rejectsAnchorWithoutExample() {
    assertThatThrownBy(
            () ->
                RubricPublicationService.validateAnchors(
                    List.of(dimensionWith(anchs(new Anchor("bajo", 25, null), med(), high())))))
        .satisfies(error -> assertCoded(error, "LLM_RUBRIC_ANCHORS_INVALID", HttpStatus.UNPROCESSABLE_ENTITY, ANCHORS_PARAMS));
  }

  @Test
  void rejectsAnchorWithBlankExample() {
    assertThatThrownBy(
            () ->
                RubricPublicationService.validateAnchors(
                    List.of(dimensionWith(anchs(new Anchor("bajo", 25, " "), med(), high())))))
        .satisfies(error -> assertCoded(error, "LLM_RUBRIC_ANCHORS_INVALID", HttpStatus.UNPROCESSABLE_ENTITY, ANCHORS_PARAMS));
  }

  @Test
  void rejectsAnchorWithoutReferenceScore() {
    assertThatThrownBy(
            () ->
                RubricPublicationService.validateAnchors(
                    List.of(
                        dimensionWith(anchs(new Anchor("bajo", null, "ejemplo"), med(), high())))))
        .satisfies(error -> assertCoded(error, "LLM_RUBRIC_ANCHORS_INVALID", HttpStatus.UNPROCESSABLE_ENTITY, ANCHORS_PARAMS));
  }

  @Test
  void rejectsNegativeReferenceScore() {
    assertThatThrownBy(
            () ->
                RubricPublicationService.validateAnchors(
                    List.of(
                        dimensionWith(anchs(new Anchor("bajo", -1, "ejemplo"), med(), high())))))
        .satisfies(error -> assertCoded(error, "LLM_RUBRIC_ANCHORS_INVALID", HttpStatus.UNPROCESSABLE_ENTITY, ANCHORS_PARAMS));
  }

  @Test
  void rejectsReferenceScoreAboveOneHundred() {
    assertThatThrownBy(
            () ->
                RubricPublicationService.validateAnchors(
                    List.of(
                        dimensionWith(anchs(new Anchor("bajo", 101, "ejemplo"), med(), high())))))
        .satisfies(error -> assertCoded(error, "LLM_RUBRIC_ANCHORS_INVALID", HttpStatus.UNPROCESSABLE_ENTITY, ANCHORS_PARAMS));
  }

  @Test
  void rejectsNonIncreasingReferenceScores() {
    assertThatThrownBy(
            () ->
                RubricPublicationService.validateAnchors(
                    List.of(
                        dimensionWith(anchs(new Anchor("bajo", 90, "ejemplo"), med(), high())))))
        .satisfies(error -> assertCoded(error, "LLM_RUBRIC_ANCHORS_INVALID", HttpStatus.UNPROCESSABLE_ENTITY, ANCHORS_PARAMS))
        .hasMessage("Los puntajes de ancla deben ser crecientes: bajo, medio y alto");
  }

  @Test
  void acceptsCompleteIncreasingAnchors() {
    assertThatCode(
            () ->
                RubricPublicationService.validateAnchors(
                    List.of(dimensionWith(anchs(low(), med(), high())))))
        .doesNotThrowAnyException();
  }

  private Anchors anchs(Anchor low, Anchor medium, Anchor high) {
    return new Anchors(low, medium, high);
  }

  private Anchor low() {
    return new Anchor("bajo", 25, "ejemplo bajo");
  }

  private Anchor med() {
    return new Anchor("medio", 60, "ejemplo medio");
  }

  private Anchor high() {
    return new Anchor("alto", 90, "ejemplo alto");
  }

  private DimensionInput dimensionWith(Anchors anchors) {
    return new DimensionInput(
        Dimension.AUTONOMY, "Autonomía", "criterio", anchors, BigDecimal.valueOf(20));
  }

  private List<DimensionDefinition> validDefinitions() {
    return List.of(
        def(Dimension.AUTONOMY, 30),
        def(Dimension.CLARITY, 25),
        def(Dimension.PROGRESSION, 20),
        def(Dimension.COMPLIANCE, 15),
        def(Dimension.EFFICIENCY, 10));
  }

  private RubricVersion versionWith(UUID family, UUID id) {
    return new RubricVersion(
        id,
        family,
        1,
        "Rúbrica",
        "DRAFT",
        1,
        null,
        List.of(
            dimensionWith(anchs(low(), med(), high())),
            dim(Dimension.CLARITY),
            dim(Dimension.PROGRESSION),
            dim(Dimension.COMPLIANCE),
            dim(Dimension.EFFICIENCY)));
  }

  private DimensionInput dim(Dimension key) {
    return new DimensionInput(
        key, key.name(), "criterio", anchs(low(), med(), high()), BigDecimal.valueOf(20));
  }

  private DimensionDefinition def(Dimension key, int weight) {
    return new DimensionDefinition(key, BigDecimal.valueOf(weight));
  }

  /** Rúbrica de bundle/pack: dimensiones de clave libre en rubric_custom_dimensions. */
  private static RubricVersion customDraft(UUID family, UUID id, String state) {
    return new RubricVersion(id, family, 1, "Bundle", state, 0, null, List.of());
  }

  private static void withCustomDimension(RubricVersionManagementPort rubrics, UUID version, BigDecimal weight,
      Anchors anchors) {
    when(rubrics.challengeCustomDimensions(version)).thenReturn(List.of(
        new RubricDraftService.DimensionCustomInput("autonomia", "Autonomía", "criterio", anchors, weight)));
  }

  private static Anchors fullAnchors() {
    return new Anchors(new Anchor("bajo", 20, "ej"), new Anchor("medio", 55, "ej"), new Anchor("alto", 90, "ej"));
  }

  @Test
  void publishesABundleDraftWithFreeKeyDimensions() {
    var rubrics = mock(RubricVersionManagementPort.class);
    var expirations = mock(CalibrationExpirationService.class);
    var service = new RubricPublicationService(rubrics, mock(RubricPublicationAuditPort.class), expirations);
    UUID course = UUID.randomUUID(), version = UUID.randomUUID(), family = UUID.randomUUID();
    when(rubrics.dimensionsOfDraft(course, version)).thenReturn(List.of());
    when(rubrics.find(course, version)).thenReturn(Optional.of(customDraft(family, version, "DRAFT")));
    withCustomDimension(rubrics, version, BigDecimal.valueOf(100), fullAnchors());
    when(rubrics.hasPreparedReferences(version, List.of("autonomia"))).thenReturn(true);
    when(rubrics.publishDraft(course, version)).thenReturn(true);
    when(expirations.rubricPublished(family))
        .thenReturn(new CalibrationExpirationService.RecalibrationNotice(false));
    assertThat(service.publish(course, version, actor).required()).isFalse();
    org.mockito.Mockito.verify(rubrics).publishDraft(course, version);
  }

  @Test
  void refusesABundleRubricThatIsNotADraftOrHasNoDimensions() {
    var rubrics = mock(RubricVersionManagementPort.class);
    var service = new RubricPublicationService(
        rubrics, mock(RubricPublicationAuditPort.class), mock(CalibrationExpirationService.class));
    UUID course = UUID.randomUUID(), version = UUID.randomUUID(), family = UUID.randomUUID();
    when(rubrics.dimensionsOfDraft(course, version)).thenReturn(List.of());
    when(rubrics.find(course, version)).thenReturn(Optional.of(customDraft(family, version, "PUBLISHED")));
    withCustomDimension(rubrics, version, BigDecimal.valueOf(100), fullAnchors());
    assertThatThrownBy(() -> service.publish(course, version, actor)).satisfies(error -> assertCoded(
        error, "LLM_RESOURCE_NOT_DRAFT", HttpStatus.CONFLICT, Map.of("resourceType", "rubric")));
  }

  @Test
  void refusesABundleDraftWithIncompleteLevelsOrWeightsOrReferences() {
    var rubrics = mock(RubricVersionManagementPort.class);
    var service = new RubricPublicationService(
        rubrics, mock(RubricPublicationAuditPort.class), mock(CalibrationExpirationService.class));
    UUID course = UUID.randomUUID(), version = UUID.randomUUID(), family = UUID.randomUUID();
    when(rubrics.dimensionsOfDraft(course, version)).thenReturn(List.of());
    when(rubrics.find(course, version)).thenReturn(Optional.of(customDraft(family, version, "DRAFT")));
    withCustomDimension(rubrics, version, BigDecimal.valueOf(100), Anchors.none());
    assertThatThrownBy(() -> service.publish(course, version, actor))
        .satisfies(error -> assertThat(error).hasMessageContaining("anclas"));
    withCustomDimension(rubrics, version, BigDecimal.ZERO, fullAnchors());
    assertThatThrownBy(() -> service.publish(course, version, actor)).isNotNull();
    withCustomDimension(rubrics, version, BigDecimal.valueOf(100), fullAnchors());
    assertThatThrownBy(() -> service.publish(course, version, actor))
        .satisfies(error -> assertCoded(error, "LLM_GOLDEN_SET_REFERENCES_INCOMPLETE",
            HttpStatus.UNPROCESSABLE_ENTITY, Map.of()));
  }

  @Test
  void refusesAVersionWithNeitherStandardNorFreeKeyDimensions() {
    var rubrics = mock(RubricVersionManagementPort.class);
    var service = new RubricPublicationService(
        rubrics, mock(RubricPublicationAuditPort.class), mock(CalibrationExpirationService.class));
    UUID course = UUID.randomUUID(), version = UUID.randomUUID();
    when(rubrics.dimensionsOfDraft(course, version)).thenReturn(List.of());
    when(rubrics.find(course, version)).thenReturn(Optional.of(customDraft(UUID.randomUUID(), version, "DRAFT")));
    assertThatThrownBy(() -> service.publish(course, version, actor)).satisfies(error -> assertCoded(
        error, "LLM_RESOURCE_NOT_DRAFT", HttpStatus.CONFLICT, Map.of("resourceType", "rubric")));
  }
}
