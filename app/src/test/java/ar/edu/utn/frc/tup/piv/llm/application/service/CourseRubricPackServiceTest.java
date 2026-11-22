package ar.edu.utn.frc.tup.piv.llm.application.service;

import static ar.edu.utn.frc.tup.piv.llm.application.service.CodedAssertions.assertCoded;
import static ar.edu.utn.frc.tup.piv.llm.application.service.CodedAssertions.assertFieldRequired;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseRubricPackPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseRubricPackPort.PackVersion;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GoldenSetRubricPackPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RubricPackAuditPort;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.CourseGoldenSetVersion;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class CourseRubricPackServiceTest {
  private final UUID courseId = UUID.randomUUID();
  private final UUID versionId = UUID.randomUUID();
  private final UUID familyId = UUID.randomUUID();
  private final UUID goldenSetId = UUID.randomUUID();
  private final CallerIdentity actor =
      new CallerIdentity("courses-service", UUID.randomUUID(), "req-1", "trace-1");

  @Test
  void createsAnEmptyPackDraft() {
    var repository = mock(CourseRubricPackPort.class);
    var created = pack("DRAFT", List.of());
    when(repository.create(eq(courseId), eq("Nuevo pack"), eq(List.of()), any()))
        .thenReturn(created);
    var service = service(repository, mock(GoldenSetRubricPackPort.class));

    var result = service.create(courseId,
        new CourseRubricPackService.PackInput(" Nuevo pack ", List.of()), actor);

    org.junit.jupiter.api.Assertions.assertEquals(created.id(), result.id());
  }

  @Test
  void ownsAPackByAChallengeSoItLeavesTheCourseListAndFailsIfThePackIsNotTheCourses() {
    var repository = mock(CourseRubricPackPort.class);
    UUID challenge = UUID.randomUUID();
    when(repository.ownByChallenge(courseId, versionId, challenge)).thenReturn(true);
    when(repository.ownByChallenge(courseId, goldenSetId, challenge)).thenReturn(false);
    var service = service(repository, mock(GoldenSetRubricPackPort.class));

    service.ownByChallenge(courseId, versionId, challenge);

    org.mockito.Mockito.verify(repository).ownByChallenge(courseId, versionId, challenge);
    assertThrows(ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException.class,
        () -> service.ownByChallenge(courseId, goldenSetId, challenge));
  }

  @Test
  void rejectsDuplicateKeysAndIncompleteAnchorsInDrafts() {
    var service = service(mock(CourseRubricPackPort.class), mock(GoldenSetRubricPackPort.class));
    var duplicate = dimension("argumentacion", BigDecimal.valueOf(50));
    // Niveles a medias (falta el alto): inválidos. Sin ningún nivel, en cambio, son válidos (bundle v2).
    var incomplete = new RubricDraftService.DimensionCustomInput("evidencia", "Evidencia",
        "Criterio", partialAnchors(), BigDecimal.valueOf(50));

    var duplicateKey = assertThrows(CodedException.class, () -> service.create(courseId,
        new CourseRubricPackService.PackInput("Pack", List.of(duplicate, duplicate)), actor));
    assertCoded(duplicateKey, "LLM_RUBRIC_DIMENSIONS_INVALID", HttpStatus.UNPROCESSABLE_ENTITY,
        Map.of("dimensionKey", "argumentacion"));
    assertEquals("Cada dimensión requiere clave, nombre y criterio", duplicateKey.getMessage());
    var anchors = assertThrows(CodedException.class, () -> service.create(courseId,
        new CourseRubricPackService.PackInput("Pack", List.of(incomplete)), actor));
    assertCoded(anchors, "LLM_RUBRIC_ANCHORS_INVALID", HttpStatus.UNPROCESSABLE_ENTITY,
        Map.of("dimensionKey", "evidencia"));
    var weight = assertThrows(CodedException.class, () -> service.create(courseId,
        new CourseRubricPackService.PackInput("Pack", List.of(dimension("peso", BigDecimal.ZERO))), actor));
    assertCoded(weight, "LLM_RUBRIC_WEIGHTS_INVALID", HttpStatus.UNPROCESSABLE_ENTITY,
        Map.of("min", 0, "max", 100));
    assertEquals("Cada peso debe ser mayor que cero y no superar 100", weight.getMessage());
  }

  @Test
  void rejectsMissingOrTooLongNamesAndMissingDimensionsInDrafts() {
    var service = service(mock(CourseRubricPackPort.class), mock(GoldenSetRubricPackPort.class));

    var blank = assertThrows(CodedException.class, () -> service.create(courseId,
        new CourseRubricPackService.PackInput(" ", List.of()), actor));
    assertFieldRequired(blank, "name");
    assertEquals("El nombre del pack es obligatorio", blank.getMessage());
    var tooLong = assertThrows(CodedException.class, () -> service.create(courseId,
        new CourseRubricPackService.PackInput("x".repeat(161), List.of()), actor));
    assertCoded(tooLong, "VALIDATION_ERROR", HttpStatus.UNPROCESSABLE_ENTITY);
    assertEquals(List.of(Map.of("field", "name", "code", "VALIDATION_TOO_LONG",
        "params", Map.of("max", 160))), tooLong.errors());
    assertEquals("El nombre del pack es obligatorio", tooLong.getMessage());
    var noDimensions = assertThrows(CodedException.class, () -> service.create(courseId,
        new CourseRubricPackService.PackInput("Pack", null), actor));
    assertFieldRequired(noDimensions, "dimensions");
    assertEquals("Las dimensiones del pack son obligatorias", noDimensions.getMessage());
  }

  @Test
  void rejectsPublishingWhenTheDraftWeightsOrAnchorsAreInvalid() {
    var repository = mock(CourseRubricPackPort.class);
    var service = service(repository, mock(GoldenSetRubricPackPort.class));
    when(repository.find(courseId, versionId)).thenReturn(Optional.of(pack("DRAFT",
        List.of(dimension("argumentacion", BigDecimal.valueOf(60))))));

    var weights = assertThrows(CodedException.class,
        () -> service.publish(courseId, versionId, goldenSetId, actor));
    assertCoded(weights, "LLM_RUBRIC_WEIGHTS_INVALID", HttpStatus.UNPROCESSABLE_ENTITY,
        Map.of("expectedSum", 100));

    var partial = new RubricDraftService.DimensionCustomInput("evidencia", "Evidencia",
        "Criterio", partialAnchors(), BigDecimal.valueOf(100));
    when(repository.find(courseId, versionId)).thenReturn(Optional.of(pack("DRAFT", List.of(partial))));
    var anchors = assertThrows(CodedException.class,
        () -> service.publish(courseId, versionId, goldenSetId, actor));
    assertCoded(anchors, "LLM_RUBRIC_ANCHORS_INVALID", HttpStatus.UNPROCESSABLE_ENTITY,
        Map.of("dimensionKey", "evidencia"));

    // Sin niveles la dimensión es válida para publicar: la falla no es de anclas.
    var noLevels = new RubricDraftService.DimensionCustomInput("evidencia", "Evidencia",
        "Criterio", RubricDraftService.Anchors.none(), BigDecimal.valueOf(100));
    when(repository.find(courseId, versionId)).thenReturn(Optional.of(pack("DRAFT", List.of(noLevels))));
    var notAnchors = assertThrows(CodedException.class,
        () -> service.publish(courseId, versionId, goldenSetId, actor));
    org.junit.jupiter.api.Assertions.assertNotEquals("LLM_RUBRIC_ANCHORS_INVALID", notAnchors.code());
  }

  private static RubricDraftService.Anchors partialAnchors() {
    var anchor = new RubricDraftService.Anchor("Conducta observable", 20, "Ejemplo");
    return new RubricDraftService.Anchors(anchor, null, anchor);
  }

  @Test
  void rejectsPublishingWithAGoldenSetThatIsNotPublishedInTheCourse() {
    var repository = mock(CourseRubricPackPort.class);
    var goldenSets = mock(GoldenSetRubricPackPort.class);
    when(repository.find(courseId, versionId)).thenReturn(Optional.of(pack("DRAFT",
        List.of(dimension("argumentacion", BigDecimal.valueOf(100))))));
    when(goldenSets.find(courseId, goldenSetId)).thenReturn(Optional.empty());
    var service = service(repository, goldenSets);

    var error = assertThrows(CodedException.class,
        () -> service.publish(courseId, versionId, goldenSetId, actor));
    assertCoded(error, "LLM_GOLDEN_SET_NOT_PUBLISHED", HttpStatus.UNPROCESSABLE_ENTITY,
        Map.of("goldenSetId", goldenSetId.toString()));
    assertEquals("Seleccioná un Golden Set publicado del mismo curso", error.getMessage());
  }

  @Test
  void rejectsPublishingWhenThePackIsNoLongerAPublishableDraft() {
    var repository = mock(CourseRubricPackPort.class);
    var goldenSets = mock(GoldenSetRubricPackPort.class);
    when(repository.find(courseId, versionId)).thenReturn(Optional.of(pack("DRAFT",
        List.of(dimension("argumentacion", BigDecimal.valueOf(100))))));
    when(goldenSets.find(courseId, goldenSetId)).thenReturn(Optional.of(
        new GoldenSetRubricPackPort.GoldenSet(goldenSetId, "PUBLISHED")));
    when(goldenSets.hasCompleteReferenceScores(goldenSetId, List.of("argumentacion")))
        .thenReturn(true);
    when(repository.publish(courseId, versionId)).thenReturn(false);
    var service = service(repository, goldenSets);

    var error = assertThrows(CodedException.class,
        () -> service.publish(courseId, versionId, goldenSetId, actor));
    assertCoded(error, "LLM_RESOURCE_NOT_DRAFT", HttpStatus.CONFLICT,
        Map.of("resourceType", "rubricPack"));
    assertEquals("El pack ya no es un borrador publicable", error.getMessage());
  }

  @Test
  void rejectsDerivingWhenTheGoldenSetCannotOriginateANewDraft() {
    var repository = mock(CourseRubricPackPort.class);
    var goldenSets = mock(GoldenSetRubricPackPort.class);
    when(repository.find(courseId, versionId)).thenReturn(Optional.of(pack("DRAFT",
        List.of(dimension("argumentacion", BigDecimal.valueOf(100))))));
    when(goldenSets.find(courseId, goldenSetId)).thenReturn(Optional.of(
        new GoldenSetRubricPackPort.GoldenSet(goldenSetId, "PUBLISHED")));
    when(goldenSets.createNextDraft(any(), any(), any(), any(), any())).thenReturn(Optional.empty());
    var service = service(repository, goldenSets);

    var error = assertThrows(CodedException.class,
        () -> service.deriveGoldenSet(courseId, versionId, goldenSetId, actor));
    assertCoded(error, "LLM_VERSION_SOURCE_NOT_PUBLISHED", HttpStatus.CONFLICT,
        Map.of("resourceType", "goldenSet"));
  }

  @Test
  void rejectsCloningAPackThatIsNotPublished() {
    var repository = mock(CourseRubricPackPort.class);
    when(repository.createNext(courseId, versionId, actor.delegatedUserId()))
        .thenReturn(Optional.empty());
    var service = service(repository, mock(GoldenSetRubricPackPort.class));

    var error = assertThrows(CodedException.class,
        () -> service.nextVersion(courseId, versionId, actor));
    assertCoded(error, "LLM_VERSION_SOURCE_NOT_PUBLISHED", HttpStatus.CONFLICT,
        Map.of("resourceType", "rubricPack"));
  }

  @Test
  void publishesThreeCompleteDimensionsWhoseWeightsSumOneHundred() {
    var repository = mock(CourseRubricPackPort.class);
    var draft = pack("DRAFT", List.of(
        dimension("argumentacion", BigDecimal.valueOf(35)),
        dimension("evidencia", BigDecimal.valueOf(35)),
        dimension("claridad", BigDecimal.valueOf(30))));
    var published = new PackVersion(versionId, familyId, 1, draft.name(), "PUBLISHED", 1,
        draft.dimensions());
    var goldenSets = mock(GoldenSetRubricPackPort.class);
    when(goldenSets.find(courseId, goldenSetId)).thenReturn(Optional.of(
        new GoldenSetRubricPackPort.GoldenSet(goldenSetId, "PUBLISHED")));
    when(goldenSets.hasCompleteReferenceScores(eq(goldenSetId), any())).thenReturn(true);
    when(repository.find(courseId, versionId)).thenReturn(Optional.of(draft), Optional.of(published));
    when(repository.publish(courseId, versionId)).thenReturn(true);
    var service = service(repository, goldenSets);

    assertDoesNotThrow(() -> service.publish(courseId, versionId, goldenSetId, actor));
    verify(repository).publish(courseId, versionId);
  }

  @Test
  void rejectsPublishingWhenGoldenSetMissesARequiredDimensionReference() {
    var repository = mock(CourseRubricPackPort.class);
    var goldenSets = mock(GoldenSetRubricPackPort.class);
    var draft = pack("DRAFT", List.of(dimension("argumentacion", BigDecimal.valueOf(100))));
    when(repository.find(courseId, versionId)).thenReturn(Optional.of(draft));
    when(goldenSets.find(courseId, goldenSetId)).thenReturn(Optional.of(
        new GoldenSetRubricPackPort.GoldenSet(goldenSetId, "PUBLISHED")));
    when(goldenSets.hasCompleteReferenceScores(goldenSetId, List.of("argumentacion"))).thenReturn(false);
    var service = service(repository, goldenSets);

    var error = assertThrows(CodedException.class,
        () -> service.publish(courseId, versionId, goldenSetId, actor));
    assertCoded(error, "LLM_GOLDEN_SET_REFERENCES_INCOMPLETE", HttpStatus.UNPROCESSABLE_ENTITY);
    org.mockito.Mockito.verify(repository, org.mockito.Mockito.never()).publish(courseId, versionId);
  }

  @Test
  void derivesGoldenSetAndStampsPackDimensions() {
    var repository = mock(CourseRubricPackPort.class);
    var goldenSets = mock(GoldenSetRubricPackPort.class);
    var draft = pack("DRAFT", List.of(
        dimension("argumentacion", BigDecimal.valueOf(60)),
        dimension("claridad", BigDecimal.valueOf(40))));
    when(repository.find(courseId, versionId)).thenReturn(Optional.of(draft));
    when(goldenSets.find(courseId, goldenSetId)).thenReturn(Optional.of(
        new GoldenSetRubricPackPort.GoldenSet(goldenSetId, "PUBLISHED")));
    var derivedId = UUID.randomUUID();
    var derived = new CourseGoldenSetVersion(derivedId, UUID.randomUUID(), 2, "DRAFT", goldenSetId,
        versionId, List.of("argumentacion", "claridad"));
    when(goldenSets.createNextDraft(courseId, goldenSetId, actor.delegatedUserId(),
        versionId, List.of("argumentacion", "claridad"))).thenReturn(Optional.of(derived));
    var service = service(repository, goldenSets);

    var result = service.deriveGoldenSet(courseId, versionId, goldenSetId, actor);

    org.junit.jupiter.api.Assertions.assertEquals(derivedId, result.id());
    org.junit.jupiter.api.Assertions.assertEquals(List.of("argumentacion", "claridad"),
        result.preparedDimensionKeys());
    org.junit.jupiter.api.Assertions.assertEquals(versionId, result.preparedForRubricVersionId());
  }

  @Test
  void rejectsDerivingFromAGoldenSetThatIsNotPublished() {
    var repository = mock(CourseRubricPackPort.class);
    var goldenSets = mock(GoldenSetRubricPackPort.class);
    var draft = pack("DRAFT", List.of(dimension("argumentacion", BigDecimal.valueOf(100))));
    when(repository.find(courseId, versionId)).thenReturn(Optional.of(draft));
    when(goldenSets.find(courseId, goldenSetId)).thenReturn(Optional.of(
        new GoldenSetRubricPackPort.GoldenSet(goldenSetId, "DRAFT")));
    var service = service(repository, goldenSets);

    var error = assertThrows(CodedException.class,
        () -> service.deriveGoldenSet(courseId, versionId, goldenSetId, actor));
    assertCoded(error, "LLM_GOLDEN_SET_NOT_PUBLISHED", HttpStatus.UNPROCESSABLE_ENTITY,
        Map.of("goldenSetId", goldenSetId.toString()));
    org.mockito.Mockito.verify(goldenSets, org.mockito.Mockito.never())
        .createNextDraft(any(), any(), any(), any(), any());
  }

  @Test
  void aPackInUseIsNotRetired() {
    var repository = mock(CourseRubricPackPort.class);
    when(repository.find(courseId, versionId)).thenReturn(Optional.of(mock(CourseRubricPackPort.PackVersion.class)));
    when(repository.retire(courseId, versionId, actor.delegatedUserId())).thenReturn(false);
    var service = service(repository, mock(GoldenSetRubricPackPort.class));

    var error = assertThrows(CodedException.class,
        () -> service.retire(courseId, versionId, actor));
    assertCoded(error, "LLM_RESOURCE_IN_USE", HttpStatus.CONFLICT,
        Map.of("resourceType", "rubricPack"));
  }

  @Test
  void aPackThatDoesNotExistInTheCourseIsNotFoundWhenRetired() {
    var repository = mock(CourseRubricPackPort.class);
    when(repository.find(courseId, versionId)).thenReturn(Optional.empty());
    var service = service(repository, mock(GoldenSetRubricPackPort.class));

    assertThrows(ResourceNotFoundException.class, () -> service.retire(courseId, versionId, actor));
    verify(repository, org.mockito.Mockito.never()).retire(any(), any(), any());
  }

  @Test
  void retiresAPackThatIsNotInUse() {
    var repository = mock(CourseRubricPackPort.class);
    when(repository.find(courseId, versionId)).thenReturn(Optional.of(mock(CourseRubricPackPort.PackVersion.class)));
    when(repository.retire(courseId, versionId, actor.delegatedUserId())).thenReturn(true);
    var service = service(repository, mock(GoldenSetRubricPackPort.class));

    assertDoesNotThrow(() -> service.retire(courseId, versionId, actor));
    verify(repository).retire(courseId, versionId, actor.delegatedUserId());
  }

  @Test
  void updatesADraftRemovingTwoOfFiveInstitutionalDimensionsAndAddingThreeNewOnes() {
    var repository = mock(CourseRubricPackPort.class);
    var fiveInstitutional = List.of(
        dimension("autonomy", BigDecimal.valueOf(20)),
        dimension("clarity", BigDecimal.valueOf(20)),
        dimension("progression", BigDecimal.valueOf(20)),
        dimension("compliance", BigDecimal.valueOf(20)),
        dimension("efficiency", BigDecimal.valueOf(20)));
    org.junit.jupiter.api.Assertions.assertEquals(5, fiveInstitutional.size());
    var threeOfFiveKeptPlusThreeNew = List.of(
        dimension("progression", BigDecimal.valueOf(20)),
        dimension("compliance", BigDecimal.valueOf(20)),
        dimension("efficiency", BigDecimal.valueOf(20)),
        dimension("argumentacion", BigDecimal.valueOf(20)),
        dimension("evidencia", BigDecimal.valueOf(10)),
        dimension("claridad", BigDecimal.valueOf(10)));
    when(repository.update(courseId, versionId, 1, "Pack", threeOfFiveKeptPlusThreeNew))
        .thenReturn(true);
    var updated = pack("DRAFT", threeOfFiveKeptPlusThreeNew);
    when(repository.find(courseId, versionId)).thenReturn(Optional.of(updated));
    var service = service(repository, mock(GoldenSetRubricPackPort.class));

    var result = service.update(courseId, versionId, 1,
        new CourseRubricPackService.PackInput("Pack", threeOfFiveKeptPlusThreeNew), actor);

    org.junit.jupiter.api.Assertions.assertEquals(6, result.dimensions().size());
    verify(repository).update(courseId, versionId, 1, "Pack", threeOfFiveKeptPlusThreeNew);
  }

  @Test
  void clonesPublishedPackAsANewDraftWithoutChangingTheSourceVersion() {
    var repository = mock(CourseRubricPackPort.class);
    var source = pack("PUBLISHED", List.of(dimension("argumentacion", BigDecimal.valueOf(100))));
    var next = new PackVersion(UUID.randomUUID(), familyId, 2, source.name(), "DRAFT", 1,
        source.dimensions());
    when(repository.createNext(courseId, versionId, actor.delegatedUserId()))
        .thenReturn(Optional.of(next));
    var service = service(repository, mock(GoldenSetRubricPackPort.class));

    var created = service.nextVersion(courseId, versionId, actor);

    org.junit.jupiter.api.Assertions.assertEquals(next.id(), created.id());
    org.junit.jupiter.api.Assertions.assertEquals("DRAFT", created.state());
    verify(repository).createNext(courseId, versionId, actor.delegatedUserId());
  }

  private PackVersion pack(String state, List<RubricDraftService.DimensionCustomInput> dimensions) {
    return new PackVersion(versionId, familyId, 1, "Pack", state, 1, dimensions);
  }

  private CourseRubricPackService service(CourseRubricPackPort repository,
      GoldenSetRubricPackPort goldenSets) {
    return new CourseRubricPackService(repository, mock(RubricPackAuditPort.class), goldenSets,
        mock(CalibrationExpirationService.class));
  }

  private RubricDraftService.DimensionCustomInput dimension(String key, BigDecimal weight) {
    var anchors = new RubricDraftService.Anchors(
        new RubricDraftService.Anchor("Bajo", 20, "Ejemplo bajo"),
        new RubricDraftService.Anchor("Medio", 60, "Ejemplo medio"),
        new RubricDraftService.Anchor("Alto", 90, "Ejemplo alto"));
    return new RubricDraftService.DimensionCustomInput(key, key, "Criterio", anchors, weight);
  }
}
