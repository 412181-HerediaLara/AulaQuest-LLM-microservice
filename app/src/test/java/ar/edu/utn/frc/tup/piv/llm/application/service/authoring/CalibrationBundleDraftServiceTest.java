package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.calibration.CalibrationDraftService;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftPort.ResourceSelection;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RubricConfirmationLookupPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillVersionPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseGoldenSetService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseRubricPackService;
import ar.edu.utn.frc.tup.piv.llm.application.port.in.SkillManagementUseCase;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleTarget;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidRubricBundleException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Reglas del borrador desde un bundle que no dependen de la base: replay, validación previa y claves de skill. */
class CalibrationBundleDraftServiceTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID KEY = UUID.randomUUID();
  private static final UUID DRAFT = UUID.randomUUID();
  private static final CallerIdentity ACTOR = new CallerIdentity("bff", UUID.randomUUID(), null, null, true);

  private final CourseRubricPackService packs = mock(CourseRubricPackService.class);
  private final CourseGoldenSetService goldenSets = mock(CourseGoldenSetService.class);
  private final BundlePromptApprover prompts = mock(BundlePromptApprover.class);
  private final CalibrationDraftService calibrations = mock(CalibrationDraftService.class);
  private final RubricConfirmationLookupPort confirmations = mock(RubricConfirmationLookupPort.class);
  private final SkillManagementUseCase skills = mock(SkillManagementUseCase.class);
  private final SkillVersionPort skillVersions = mock(SkillVersionPort.class);
  private final ar.edu.utn.frc.tup.piv.llm.application.port.out.ChallengeSubcalibrationPort courseRuns =
      mock(ar.edu.utn.frc.tup.piv.llm.application.port.out.ChallengeSubcalibrationPort.class);
  private final ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunTargetsPort runs =
      mock(ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunTargetsPort.class);
  private final ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillSnapshotPort snapshots =
      mock(ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillSnapshotPort.class);
  private final CalibrationBundleDraftService service = new CalibrationBundleDraftService(packs, goldenSets, prompts,
      calibrations, confirmations, new BundleSkillSupport(skills, skillVersions, courseRuns, runs, snapshots));

  @Test
  void theSameKeyReturnsTheDraftCreatedBeforeWithoutCreatingAnything() {
    UUID rubric = UUID.randomUUID();
    UUID golden = UUID.randomUUID();
    UUID skill = UUID.randomUUID();
    when(calibrations.findIdByCreationKey(COURSE, KEY, ACTOR)).thenReturn(Optional.of(DRAFT));
    when(calibrations.getResourceSelection(DRAFT, ACTOR))
        .thenReturn(new ResourceSelection(rubric, golden, null, List.of(skill)));

    var created = service.create(COURSE, KEY, BundleFixtures.bundle(3), ACTOR);

    assertThat(created.draftId()).isEqualTo(DRAFT);
    assertThat(created.rubricVersionId()).isEqualTo(rubric);
    assertThat(created.goldenSetVersionId()).isEqualTo(golden);
    assertThat(created.skillVersionIds()).containsExactly(skill);
    assertThat(created.warnings()).isEmpty();
    verifyNoInteractions(packs, goldenSets, prompts, skills, skillVersions);
    verify(calibrations, never()).create(any(), any(), any(), any(), any());
  }

  @Test
  void theSameKeyWithAnotherBodyIsAConflictAndCreatesNothing() {
    when(calibrations.findIdByCreationKey(COURSE, KEY, ACTOR)).thenReturn(Optional.of(DRAFT));
    when(calibrations.findCreationRequestHash(COURSE, KEY, ACTOR)).thenReturn(Optional.of("huella-del-otro-cuerpo"));

    assertThatThrownBy(() -> service.create(COURSE, KEY, BundleFixtures.bundle(3), ACTOR))
        .isInstanceOfSatisfying(CodedException.class,
            error -> assertThat(error.code()).isEqualTo(CatalogCodes.LLM_IDEMPOTENCY_KEY_REUSED));
    verifyNoInteractions(packs, goldenSets, prompts, skills, skillVersions);
    verify(calibrations, never()).create(any(), any(), any(), any(), any());
  }

  @Test
  void theSameKeyWithTheSameBodyReplaysTheDraft() {
    ObjectNode bundle = BundleFixtures.bundle(3);
    UUID rubric = UUID.randomUUID();
    UUID golden = UUID.randomUUID();
    when(calibrations.findIdByCreationKey(COURSE, KEY, ACTOR)).thenReturn(Optional.of(DRAFT));
    when(calibrations.findCreationRequestHash(COURSE, KEY, ACTOR))
        .thenReturn(Optional.of(CalibrationBundleDraftService.requestHash(bundle)));
    when(calibrations.getResourceSelection(DRAFT, ACTOR))
        .thenReturn(new ResourceSelection(rubric, golden, null, List.of()));

    assertThat(service.create(COURSE, KEY, bundle, ACTOR).draftId()).isEqualTo(DRAFT);
  }

  @Test
  void theRequestHashChangesWithTheBody() {
    ObjectNode bundle = BundleFixtures.bundle(3);
    ObjectNode other = BundleFixtures.bundle(3);
    other.put("schema_version", 1);
    other.put("rubric_name_extra", "x");

    assertThat(CalibrationBundleDraftService.requestHash(bundle)).hasSize(64)
        .isEqualTo(CalibrationBundleDraftService.requestHash(BundleFixtures.bundle(3)))
        .isNotEqualTo(CalibrationBundleDraftService.requestHash(other));
  }

  @Test
  void anInvalidBundleIsRejectedBeforeTouchingAnyStore() {
    ObjectNode broken = BundleFixtures.bundle(3);
    broken.put("schema_version", 9);
    when(calibrations.findIdByCreationKey(COURSE, KEY, ACTOR)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.create(COURSE, KEY, broken, ACTOR))
        .isInstanceOf(InvalidRubricBundleException.class);
    verifyNoInteractions(packs, goldenSets, prompts, skills, skillVersions);
    verify(calibrations, never()).create(any(), any(), any(), any(), any());
  }

  @Test
  void aCatalogSkillWithoutAPublishedVersionStopsTheBundleBeforeAnythingIsSaved() {
    JsonNode bundle = v2WithSkills("{\"key\":\"no-publicada\"}");
    when(calibrations.findIdByCreationKey(COURSE, KEY, ACTOR)).thenReturn(Optional.empty());
    when(skillVersions.findVersions("no-publicada")).thenReturn(List.of());

    assertThatThrownBy(() -> service.create(COURSE, KEY, bundle, ACTOR))
        .isInstanceOf(CodedException.class);
    verifyNoInteractions(packs, goldenSets, prompts, skills);
    verify(calibrations, never()).create(any(), any(), any(), any(), any());
  }

  @Test
  void inlineSkillKeysAreReadableSlugsWithASuffixAndStayInsideTheLimit() {
    String key = CalibrationBundleDraftService.inlineKey("Tono del tutor — ¡Ñandú! ética de muy largo nombre que sigue");

    assertThat(key).matches("[a-z0-9-]{1,60}");
    assertThat(key).startsWith("tono-del-tutor");
    assertThat(key).matches(".*-[0-9a-f]{8}");
    assertThat(CalibrationBundleDraftService.inlineKey("¡¡¡")).startsWith("skill-");
  }

  private static JsonNode v2WithSkills(String skillJson) {
    try {
      ObjectNode root = (ObjectNode) new com.fasterxml.jackson.databind.ObjectMapper()
          .readTree(CalibrationBundleDraftServiceTest.class.getResourceAsStream("/bundle/rubric-bundle-v2-course.json"));
      var dimensions = (com.fasterxml.jackson.databind.node.ArrayNode) root.get("dimensions");
      JsonNode levels = dimensions.get(0).get("levels");
      dimensions.forEach(d -> {
        if (!d.has("levels")) {
          ((ObjectNode) d).set("levels", levels);
        }
      });
      root.set("skills", new com.fasterxml.jackson.databind.ObjectMapper().createArrayNode()
          .add(BundleFixtures.read(skillJson)));
      return root;
    } catch (java.io.IOException unreadable) {
      throw new IllegalStateException(unreadable);
    }
  }

  // ---- KD6: un desafío hereda del curso la rúbrica y las skills

  private static ObjectNode inheriting() {
    try (var in = CalibrationBundleDraftServiceTest.class
        .getResourceAsStream("/bundle/rubric-bundle-v2-challenge-inherit.json")) {
      return (ObjectNode) BundleFixtures.MAPPER.readTree(in);
    } catch (java.io.IOException e) {
      throw new java.io.UncheckedIOException(e);
    }
  }

  private static ar.edu.utn.frc.tup.piv.llm.application.service.CourseRubricPackService.PackVersion courseRubric(
      UUID id, String... keys) {
    var dimensions = java.util.Arrays.stream(keys).map(key -> new ar.edu.utn.frc.tup.piv.llm.application.service
        .RubricDraftService.DimensionCustomInput(key, key, "criterio", null, java.math.BigDecimal.TEN)).toList();
    return new ar.edu.utn.frc.tup.piv.llm.application.service.CourseRubricPackService.PackVersion(id, UUID.randomUUID(),
        1, "Rúbrica del curso", "PUBLISHED", 1, dimensions);
  }

  private void courseHasActiveCalibration(UUID run, UUID rubric, String... keys) {
    when(courseRuns.activeCourseRun(COURSE)).thenReturn(Optional.of(run));
    when(runs.findTargets(COURSE, run)).thenReturn(Optional.of(
        new ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunTargets(rubric, UUID.randomUUID())));
    when(packs.get(COURSE, rubric)).thenReturn(courseRubric(rubric, keys));
  }

  @Test
  void aChallengeWithoutDimensionsUsesTheCourseRubricAndTheExactSkillVersionsOfItsActiveCalibration() {
    UUID run = UUID.randomUUID();
    UUID rubric = UUID.randomUUID();
    UUID skillA = UUID.randomUUID();
    UUID skillB = UUID.randomUUID();
    courseHasActiveCalibration(run, rubric, "razonamiento", "casos_borde", "estilo");
    when(snapshots.findSnapshots(run)).thenReturn(List.of(snapshot(run, skillA, 0), snapshot(run, skillB, 1)));
    UUID golden = UUID.randomUUID();
    when(goldenSets.createPreparedDraft(any(), any(), any(), any())).thenReturn(
        new ar.edu.utn.frc.tup.piv.llm.domain.goldenset.CourseGoldenSetVersion(golden, UUID.randomUUID(), 1, "DRAFT",
            null, rubric, List.of()));
    when(calibrations.findIdByCreationKey(COURSE, KEY, ACTOR)).thenReturn(Optional.empty());
    when(calibrations.create(any(), any(), any(), any(), any())).thenReturn(draftOf(DRAFT));
    var selection = org.mockito.ArgumentCaptor.forClass(ResourceSelection.class);

    var created = service.create(COURSE, KEY, inheriting(), ACTOR);

    verify(packs, never()).create(any(), any(), any());
    verify(packs, never()).ownByChallenge(any(), any(), any());
    verifyNoInteractions(prompts, skills);
    verify(goldenSets).createPreparedDraft(eq(COURSE), any(), eq(
        new CourseGoldenSetService.PreparedFor(rubric, List.of("razonamiento", "casos_borde", "estilo"))), eq(ACTOR));
    verify(calibrations).create(eq(COURSE), any(), any(), selection.capture(), eq(ACTOR));
    assertThat(selection.getValue().rubricVersionId()).isEqualTo(rubric);
    assertThat(selection.getValue().skillVersionIds()).containsExactly(skillA, skillB);
    assertThat(created.rubricVersionId()).isEqualTo(rubric);
    assertThat(created.skillVersionIds()).containsExactly(skillA, skillB);
    assertThat(created.challengeId()).isNotNull();
  }

  @Test
  void aChallengeWithoutDimensionsInACourseWithoutAnActiveCalibrationIs422AtDimensionsAndSavesNothing() {
    when(calibrations.findIdByCreationKey(COURSE, KEY, ACTOR)).thenReturn(Optional.empty());
    when(courseRuns.activeCourseRun(COURSE)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.create(COURSE, KEY, inheriting(), ACTOR))
        .isInstanceOfSatisfying(InvalidRubricBundleException.class, invalid -> assertThat(invalid.violations())
            .singleElement().satisfies(violation -> {
              assertThat(violation.path()).isEqualTo("/dimensions");
              assertThat(violation.code()).isEqualTo("CHALLENGE_RUBRIC_NOT_INHERITABLE");
            }));
    verifyNoInteractions(goldenSets, prompts, skills);
    verify(packs, never()).create(any(), any(), any());
    verify(calibrations, never()).create(any(), any(), any(), any(), any());
  }

  @Test
  void theCasesOfAnInheritingChallengeMustScoreTheKeysOfTheCourseRubric() {
    courseHasActiveCalibration(UUID.randomUUID(), UUID.randomUUID(), "autonomia", "claridad");

    var result = service.validate(COURSE, inheriting());

    assertThat(result.valid()).isFalse();
    assertThat(result.errors()).extracting(v -> v.path()).containsExactly("/golden_cases/0/reference_scores",
        "/golden_cases/1/reference_scores", "/golden_cases/2/reference_scores");
    assertThat(result.errors()).allSatisfy(v -> assertThat(v.code()).isEqualTo("KEYS_MISMATCH"));
  }

  @Test
  void validateOfAnInheritingChallengeIsValidWhenTheCourseCanBeInheritedFrom() {
    courseHasActiveCalibration(UUID.randomUUID(), UUID.randomUUID(), "razonamiento", "casos_borde", "estilo");

    assertThat(service.validate(COURSE, inheriting()).valid()).isTrue();
    assertThat(service.validate(COURSE, BundleFixtures.bundle(3)).valid()).isTrue();
    verify(courseRuns, org.mockito.Mockito.times(1)).activeCourseRun(COURSE);
  }

  /** Un desafío que hereda la rúbrica también se mide con la cobertura de niveles, con las anclas del curso:
   * antes :validate no la medía y el rechazo llegaba recién al crear. */
  @Test
  void aChallengeThatInheritsTheRubricIsMeasuredForLevelCoverageWithTheCourseAnchors() {
    UUID run = UUID.randomUUID();
    UUID rubric = UUID.randomUUID();
    when(courseRuns.activeCourseRun(COURSE)).thenReturn(Optional.of(run));
    when(runs.findTargets(COURSE, run)).thenReturn(Optional.of(
        new ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunTargets(rubric, UUID.randomUUID())));
    var anchored = new ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.Anchors(
        anchor(20), anchor(60), anchor(90));
    var dimensions = java.util.stream.Stream.of("razonamiento", "casos_borde", "estilo").map(key ->
        new ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.DimensionCustomInput(key, key,
            "criterio", anchored, java.math.BigDecimal.TEN)).toList();
    when(packs.get(COURSE, rubric)).thenReturn(
        new ar.edu.utn.frc.tup.piv.llm.application.service.CourseRubricPackService.PackVersion(rubric,
            UUID.randomUUID(), 1, "Rúbrica del curso", "PUBLISHED", 1, dimensions));
    ObjectNode file = inheriting();
    var cases = (com.fasterxml.jackson.databind.node.ArrayNode) file.get("golden_cases");
    cases.addAll(cases.deepCopy());

    var result = service.validate(COURSE, file);

    assertThat(result.valid()).isFalse();
    assertThat(result.errors()).singleElement().satisfies(error -> {
      assertThat(error.path()).isEqualTo("/golden_cases");
      assertThat(error.code()).isEqualTo("LEVELS_MISSING");
      assertThat(error.params()).containsEntry("criterion", "estilo");
    });
  }

  private static ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.Anchor anchor(int score) {
    return new ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.Anchor("conducta", score, "ejemplo");
  }

  // ---- B6: el docente elige en la plataforma qué calibra

  @Test
  void anInheritingFileWithoutKindNorChallengeIdIsValidAgainstTheChosenChallenge() {
    courseHasActiveCalibration(UUID.randomUUID(), UUID.randomUUID(), "razonamiento", "casos_borde", "estilo");
    UUID chosen = UUID.randomUUID();
    ObjectNode file = inheriting();
    file.remove("kind");
    file.remove("challenge_id");

    assertThat(service.validate(COURSE, file, BundleTarget.challenge(chosen)).valid()).isTrue();
    assertThat(service.validate(COURSE, file, null).errors()).extracting(v -> v.path()).contains("/kind");
  }

  @Test
  void createWithoutChallengeIdInTheFileLinksTheDraftToTheChosenChallenge() {
    courseHasActiveCalibration(UUID.randomUUID(), UUID.randomUUID(), "razonamiento", "casos_borde", "estilo");
    when(snapshots.findSnapshots(any())).thenReturn(List.of());
    when(goldenSets.createPreparedDraft(any(), any(), any(), any())).thenReturn(
        new ar.edu.utn.frc.tup.piv.llm.domain.goldenset.CourseGoldenSetVersion(UUID.randomUUID(), UUID.randomUUID(), 1,
            "DRAFT", null, UUID.randomUUID(), List.of()));
    when(calibrations.findIdByCreationKey(COURSE, KEY, ACTOR)).thenReturn(Optional.empty());
    when(calibrations.create(any(), any(), any(), any(), any())).thenReturn(draftOf(DRAFT));
    UUID chosen = UUID.randomUUID();
    ObjectNode file = inheriting();
    file.remove("kind");
    file.remove("challenge_id");

    var created = service.create(COURSE, KEY, file, BundleTarget.challenge(chosen), ACTOR);

    assertThat(created.challengeId()).isEqualTo(chosen);
    verify(calibrations).create(eq(COURSE), eq(chosen), any(), any(), eq(ACTOR));
  }

  @Test
  void aFileForAnotherChallengeIsRejectedBeforeTouchingAnyStore() {
    ObjectNode file = inheriting();
    UUID chosen = UUID.randomUUID();
    assertThat(file.get("challenge_id").asText()).isNotEqualTo(chosen.toString());

    var validation = service.validate(COURSE, file, BundleTarget.challenge(chosen));
    assertThatThrownBy(() -> service.create(COURSE, KEY, file, BundleTarget.challenge(chosen), ACTOR))
        .isInstanceOfSatisfying(InvalidRubricBundleException.class, invalid -> assertThat(invalid.violations())
            .extracting(v -> v.code()).containsExactly(BundleTargetResolver.TARGET_MISMATCH));

    assertThat(validation.valid()).isFalse();
    assertThat(validation.errors()).extracting(v -> v.code()).containsExactly(BundleTargetResolver.TARGET_MISMATCH);
    verifyNoInteractions(packs, goldenSets, prompts, skills, skillVersions);
    verify(calibrations, never()).create(any(), any(), any(), any(), any());
  }

  @Test
  void theRequestHashOfTheCompletedFileMakesTheSameChoiceReplayTheDraft() {
    ObjectNode file = inheriting();
    file.remove("kind");
    file.remove("challenge_id");
    UUID chosen = UUID.randomUUID();
    String hash = CalibrationBundleDraftService.requestHash(
        BundleTargetResolver.resolve(file, BundleTarget.challenge(chosen)).bundle());
    when(calibrations.findIdByCreationKey(COURSE, KEY, ACTOR)).thenReturn(Optional.of(DRAFT));
    when(calibrations.findCreationRequestHash(COURSE, KEY, ACTOR)).thenReturn(Optional.of(hash));
    when(calibrations.getResourceSelection(DRAFT, ACTOR)).thenReturn(
        new ResourceSelection(UUID.randomUUID(), UUID.randomUUID(), chosen, List.of()));

    var replay = service.create(COURSE, KEY, file, BundleTarget.challenge(chosen), ACTOR);

    assertThat(replay.draftId()).isEqualTo(DRAFT);
    assertThatThrownBy(() -> service.create(COURSE, KEY, file, BundleTarget.challenge(UUID.randomUUID()), ACTOR))
        .isInstanceOf(CodedException.class);
  }

  private static ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillSnapshot snapshot(UUID run, UUID version, int order) {
    return new ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillSnapshot(UUID.randomUUID(), run, version, "clave", 1,
        "Skill", "# Skill", "hash", order, java.time.Instant.now());
  }

  private static ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft draftOf(UUID id) {
    var now = java.time.Instant.now();
    return new ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft(
        new ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft.DraftIdentity(id,
            new ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft.DraftScope(COURSE, UUID.randomUUID()),
            ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft.TargetType.CHALLENGE, UUID.randomUUID()),
        new ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft.DraftProgress(0,
            ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraftState.DRAFT, "{}"),
        new ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft.DraftTimestamps(now, now, null));
  }
}
