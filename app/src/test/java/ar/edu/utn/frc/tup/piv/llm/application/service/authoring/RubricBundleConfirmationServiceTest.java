package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import static ar.edu.utn.frc.tup.piv.llm.application.service.authoring.BundleFixtures.bundle;
import static ar.edu.utn.frc.tup.piv.llm.application.service.authoring.BundleFixtures.drafts;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.calibration.CalibrationDraftService;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationDraftRun;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RubricConfirmationLookupPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RubricDetailedPromptPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseGoldenSetService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseRubricPackService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ApprovedDetailedPrompt;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidRubricBundleException;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.CourseGoldenSetVersion;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.CourseGoldenSetView;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetCaseInput;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetDetail;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** La confirmación crea y publica todo en orden, o no crea nada. */
class RubricBundleConfirmationServiceTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID KEY = UUID.randomUUID();
  private static final UUID PACK = UUID.randomUUID();
  private static final UUID GOLDEN = UUID.randomUUID();
  private static final UUID DRAFT = UUID.randomUUID();
  private static final UUID RUN = UUID.randomUUID();
  private static final Instant NOW = Instant.parse("2026-10-30T12:00:00Z");
  private static final CallerIdentity ACTOR = new CallerIdentity("bff", UUID.randomUUID(), "req", null, true);

  private final CourseRubricPackService packs = mock(CourseRubricPackService.class);
  private final CourseGoldenSetService goldenSets = mock(CourseGoldenSetService.class);
  private final RubricDetailedPromptPort prompts = mock(RubricDetailedPromptPort.class);
  private final CalibrationDraftService calibrations = mock(CalibrationDraftService.class);
  private final RubricConfirmationLookupPort lookup = mock(RubricConfirmationLookupPort.class);
  private final CourseAiGuard guard = mock(CourseAiGuard.class);
  private final AuthoringLockService locks = mock(AuthoringLockService.class);
  private final RubricBundleConfirmationService service =
      new RubricBundleConfirmationService(packs, goldenSets,
          new BundlePromptApprover(prompts, Clock.fixed(NOW, ZoneOffset.UTC)), calibrations, lookup, new RubricBundleConfirmationService.Guards(guard, locks));

  private static RubricBundleConfirmationService.Target target(String name) {
    return new RubricBundleConfirmationService.Target(name, null);
  }

  private static RubricBundleConfirmationService.Confirmation manual(String name, UUID base, String prompt) {
    return new RubricBundleConfirmationService.Confirmation(COURSE, "MANUAL",
        new RubricBundleConfirmationService.Target(name, base), prompt, bundle(3), KEY);
  }

  private static CourseRubricPackService.PackVersion pack(UUID id, String name, String state, int version,
      RubricDraftService.DimensionCustomInput... dims) {
    return new CourseRubricPackService.PackVersion(id, UUID.randomUUID(), version, name, state, 1, List.of(dims));
  }

  /** Las dimensiones de {@code bundle(3)} tal como las guarda el pack. */
  private static RubricDraftService.DimensionCustomInput[] savedDims(String claridadLow) {
    return new RubricDraftService.DimensionCustomInput[] {saved("autonomia", "Autonomía", 60, "No lo logra"),
        saved("claridad", "Claridad", 40, claridadLow)};
  }

  private static RubricDraftService.DimensionCustomInput saved(String key, String name, int weight, String low) {
    return new RubricDraftService.DimensionCustomInput(key, name, "Qué evalúa " + key,
        new RubricDraftService.Anchors(new RubricDraftService.Anchor(low, 20, "ej"),
            new RubricDraftService.Anchor("A medias", 55, "ej"), new RubricDraftService.Anchor("Lo logra", 90, "ej")),
        java.math.BigDecimal.valueOf(weight));
  }

  @Test
  void aManualBundleNeedsNoPromptNoLockAndApprovesNothing() {
    stubHappyPath();
    when(goldenSets.createPreparedDraft(eq(COURSE), eq("A mano"), any(), eq(ACTOR)))
        .thenReturn(new CourseGoldenSetVersion(GOLDEN, UUID.randomUUID(), 1, "DRAFT", null));

    var done = service.confirm(manual(" A mano ", null, null), ACTOR);

    assertThat(done.calibrationRunId()).isEqualTo(RUN);
    verifyNoInteractions(locks, prompts);
    var cases = ArgumentCaptor.forClass(GoldenSetCaseInput.class);
    verify(goldenSets, times(3)).addCase(eq(COURSE), eq(GOLDEN), cases.capture(), eq(ACTOR));
    assertThat(cases.getValue().metadata().get("origin").asText()).isEqualTo("MANUAL");
    verify(packs).publish(COURSE, PACK, GOLDEN, ACTOR);
  }

  @Test
  void aManualBundleWithAPromptApprovesItAsEdited() {
    stubHappyPath();
    when(goldenSets.createPreparedDraft(eq(COURSE), eq("A mano"), any(), eq(ACTOR)))
        .thenReturn(new CourseGoldenSetVersion(GOLDEN, UUID.randomUUID(), 1, "DRAFT", null));

    service.confirm(manual("A mano", null, "Evaluá con criterio estricto."), ACTOR);

    var approved = ArgumentCaptor.forClass(ApprovedDetailedPrompt.class);
    verify(prompts).approve(eq(COURSE), approved.capture());
    assertThat(approved.getValue().origin()).isEqualTo(ApprovedDetailedPrompt.EDITED);
    verifyNoInteractions(locks);
  }

  @Test
  void aNewNameOfExactly160CharactersIsAccepted() {
    stubHappyPath();
    String name = "n".repeat(160);
    when(goldenSets.createPreparedDraft(eq(COURSE), eq(name), any(), eq(ACTOR)))
        .thenReturn(new CourseGoldenSetVersion(GOLDEN, UUID.randomUUID(), 1, "DRAFT", null));

    assertThat(service.confirm(manual(name, null, null), ACTOR).calibrationRunId()).isEqualTo(RUN);
  }

  @Test
  void aNewNameOf161CharactersIsRejectedBeforeCreatingAnything() {
    when(lookup.findByIdempotencyKey(COURSE, KEY)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.confirm(manual("n".repeat(161), null, null), ACTOR))
        .isInstanceOf(CodedException.class);
    verify(packs, never()).create(any(), any(), any());
    verifyNoInteractions(goldenSets, calibrations);
  }

  @Test
  void aTakenNameIsRejectedBeforeCreatingAnything() {
    when(lookup.findByIdempotencyKey(COURSE, KEY)).thenReturn(Optional.empty());
    when(packs.nameTaken(COURSE, "A mano")).thenReturn(true);

    assertThatThrownBy(() -> service.confirm(manual("A mano", null, null), ACTOR))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_RUBRIC_NAME_TAKEN));
    verify(packs, never()).create(any(), any(), any());
    verifyNoInteractions(goldenSets, calibrations);
  }

  @Test
  void aNameThatOnlyAnOldVersionKeptIsAvailableAgain() {
    stubHappyPath();
    when(goldenSets.createPreparedDraft(eq(COURSE), eq("A mano"), any(), eq(ACTOR)))
        .thenReturn(new CourseGoldenSetVersion(GOLDEN, UUID.randomUUID(), 1, "DRAFT", null));
    // La familia se renombró a «Otra»; la versión vieja todavía dice «A mano».
    when(packs.nameTaken(COURSE, "A mano")).thenReturn(false);
    when(packs.list(COURSE)).thenReturn(List.of(pack(UUID.randomUUID(), "A mano", "SUPERSEDED", 1,
        savedDims("Distinto"))));

    assertThat(service.confirm(manual("A mano", null, null), ACTOR).calibrationRunId()).isEqualTo(RUN);
    verify(packs).create(eq(COURSE), any(), eq(ACTOR));
  }

  @Test
  void withAiTheSameCriteriaUnderAnotherNameAreStillAccepted() {
    stubHappyPath();
    when(goldenSets.createPreparedDraft(eq(COURSE), eq("Nueva"), any(), eq(ACTOR)))
        .thenReturn(new CourseGoldenSetVersion(GOLDEN, UUID.randomUUID(), 1, "DRAFT", null));
    when(packs.list(COURSE)).thenReturn(List.of(pack(UUID.randomUUID(), "Otra", "PUBLISHED", 2,
        savedDims("No lo logra"))));

    var done = service.confirm(new RubricBundleConfirmationService.Confirmation(COURSE, "EXTERNAL_AI",
        target("Nueva"), "p", bundle(3), KEY), ACTOR);

    assertThat(done.calibrationRunId()).isEqualTo(RUN);
  }

  @Test
  void byHandADuplicateSaysWhichRubricItIs() {
    when(lookup.findByIdempotencyKey(COURSE, KEY)).thenReturn(Optional.empty());
    UUID other = UUID.randomUUID();
    when(packs.list(COURSE)).thenReturn(List.of(pack(other, "Otra", "PUBLISHED", 2, savedDims("No lo logra"))));

    assertThatThrownBy(() -> service.confirm(manual("Nueva", null, null), ACTOR))
        .isInstanceOfSatisfying(CodedException.class, e -> {
          assertThat(e.code()).isEqualTo(CatalogCodes.LLM_RUBRIC_DUPLICATE_CONTENT);
          assertThat(e.params()).containsEntry("rubric_version_id", other).containsEntry("name", "Otra")
              .containsEntry("version", 2);
        });
    verify(packs, never()).create(any(), any(), any());
  }

  @Test
  void byHandADimensionWithoutAnchorsIsNotADuplicate() {
    stubHappyPath();
    when(goldenSets.createPreparedDraft(eq(COURSE), eq("A mano"), any(), eq(ACTOR)))
        .thenReturn(new CourseGoldenSetVersion(GOLDEN, UUID.randomUUID(), 1, "DRAFT", null));
    var noAnchors = new RubricDraftService.DimensionCustomInput("autonomia", "Autonomía", "Qué evalúa autonomia", null,
        java.math.BigDecimal.valueOf(60));
    var noLow = new RubricDraftService.DimensionCustomInput("claridad", "Claridad", "Qué evalúa claridad",
        new RubricDraftService.Anchors(null, null, null), java.math.BigDecimal.valueOf(40));
    when(packs.list(COURSE)).thenReturn(List.of(pack(UUID.randomUUID(), "Otra", "PUBLISHED", 1, noAnchors, noLow)));

    assertThat(service.confirm(manual("A mano", null, null), ACTOR).calibrationRunId()).isEqualTo(RUN);
  }

  @Test
  void theSameKeyWithAnotherModelIsRejectedAndWithTheSameOrNoModelReplays() {
    UUID model = UUID.randomUUID();
    when(lookup.findByIdempotencyKey(COURSE, KEY)).thenReturn(Optional.of(
        new RubricConfirmationLookupPort.ConfirmedRun(RUN, PACK, GOLDEN, "RUNNING", true, false)));
    when(lookup.deploymentOf(RUN)).thenReturn(Optional.of(model));

    assertThat(service.confirm(manual("A mano", null, null), model, ACTOR).calibrationRunId()).isEqualTo(RUN);
    assertThat(service.confirm(manual("A mano", null, null), ACTOR).calibrationRunId()).isEqualTo(RUN);
    assertThatThrownBy(() -> service.confirm(manual("A mano", null, null), UUID.randomUUID(), ACTOR))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_IDEMPOTENCY_KEY_REUSED));
    verifyNoInteractions(packs, goldenSets, prompts, calibrations, guard);
  }

  @Test
  void aKeyUsedByNewCasesOfAPackIsRejected() {
    when(lookup.findByIdempotencyKey(COURSE, KEY)).thenReturn(Optional.of(
        new RubricConfirmationLookupPort.ConfirmedRun(RUN, PACK, GOLDEN, "RUNNING", true, true)));

    assertThatThrownBy(() -> service.confirm(manual("A mano", null, null), ACTOR))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_IDEMPOTENCY_KEY_REUSED));
    verifyNoInteractions(packs, goldenSets, prompts, calibrations, guard);
  }

  @Test
  void byHandDifferentLevelsOrADraftAreNotADuplicate() {
    stubHappyPath();
    when(goldenSets.createPreparedDraft(eq(COURSE), eq("A mano"), any(), eq(ACTOR)))
        .thenReturn(new CourseGoldenSetVersion(GOLDEN, UUID.randomUUID(), 1, "DRAFT", null));
    when(packs.list(COURSE)).thenReturn(List.of(pack(UUID.randomUUID(), "Otra", "PUBLISHED", 1, savedDims("Distinto")),
        pack(UUID.randomUUID(), "Borrador", "DRAFT", 1, savedDims("No lo logra"))));

    assertThat(service.confirm(manual("A mano", null, null), ACTOR).calibrationRunId()).isEqualTo(RUN);
  }

  @Test
  void byHandTheSameCriteriaAndLevelsAreADuplicate() {
    when(lookup.findByIdempotencyKey(COURSE, KEY)).thenReturn(Optional.empty());
    when(packs.list(COURSE)).thenReturn(List.of(pack(UUID.randomUUID(), "Otra", "SUPERSEDED", 1,
        savedDims("  no lo   LOGRA "))));

    assertThatThrownBy(() -> service.confirm(manual("A mano", null, null), ACTOR))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_RUBRIC_DUPLICATE_CONTENT));
  }

  @Test
  void withABaseItSavesTheNextVersionOfThatFamilyWhenTheCasesChange() {
    stubHappyPath();
    UUID base = UUID.randomUUID();
    UUID next = UUID.randomUUID();
    when(packs.get(COURSE, base)).thenReturn(pack(base, "Rúbrica 1", "PUBLISHED", 1, savedDims("No lo logra")));
    when(packs.nextVersion(COURSE, base, ACTOR)).thenReturn(pack(next, "Rúbrica 1", "DRAFT", 2));
    when(packs.update(eq(COURSE), eq(next), eq(1L), any(), eq(ACTOR)))
        .thenReturn(pack(next, "Rúbrica 1", "DRAFT", 2));
    when(goldenSets.createPreparedDraft(eq(COURSE), eq("Rúbrica 1 · v2"), any(), eq(ACTOR)))
        .thenReturn(new CourseGoldenSetVersion(GOLDEN, UUID.randomUUID(), 1, "DRAFT", null));

    var done = service.confirm(manual(null, base, null), ACTOR);

    assertThat(done.rubricVersionId()).isEqualTo(next);
    var input = ArgumentCaptor.forClass(CourseRubricPackService.PackInput.class);
    verify(packs).update(eq(COURSE), eq(next), eq(1L), input.capture(), eq(ACTOR));
    assertThat(input.getValue().name()).isEqualTo("Rúbrica 1");
    assertThat(input.getValue().dimensions()).hasSize(2);
    verify(packs, never()).create(any(), any(), any());
    verify(packs, never()).list(any());
    verify(packs).publish(COURSE, next, GOLDEN, ACTOR);
  }

  @Test
  void withABaseTheNameIsTheFamilysAndALongOneIsCutForTheGoldenSet() {
    stubHappyPath();
    UUID base = UUID.randomUUID();
    UUID next = UUID.randomUUID();
    String longName = "r".repeat(160);
    when(packs.get(COURSE, base)).thenReturn(pack(base, longName, "PUBLISHED", 9));
    when(packs.nextVersion(COURSE, base, ACTOR)).thenReturn(pack(next, longName, "DRAFT", 10));
    when(packs.update(eq(COURSE), eq(next), eq(1L), any(), eq(ACTOR))).thenReturn(pack(next, longName, "DRAFT", 10));
    when(goldenSets.createPreparedDraft(eq(COURSE), eq("r".repeat(154) + " · v10"), any(), eq(ACTOR)))
        .thenReturn(new CourseGoldenSetVersion(GOLDEN, UUID.randomUUID(), 1, "DRAFT", null));

    assertThat(service.confirm(new RubricBundleConfirmationService.Confirmation(COURSE, "EXTERNAL_AI",
        new RubricBundleConfirmationService.Target(longName, base), "p", bundle(3), KEY), ACTOR).rubricVersionId())
        .isEqualTo(next);

    assertThatThrownBy(() -> service.confirm(manual("Otro nombre", base, null), ACTOR))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.errors()).singleElement().satisfies(err -> assertThat(err)
                .containsEntry("field", "rubric_name")));
  }

  @Test
  void withABaseIdenticalInCriteriaLevelsAndCasesItIsRejectedBeforeCreatingAnything() {
    when(lookup.findByIdempotencyKey(COURSE, KEY)).thenReturn(Optional.empty());
    UUID base = UUID.randomUUID();
    when(packs.get(COURSE, base)).thenReturn(pack(base, "Rúbrica 1", "PUBLISHED", 1, savedDims("No lo logra")));
    stubBaseGoldenSet(base, 30);

    assertThatThrownBy(() -> service.confirm(manual(null, base, null), ACTOR))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_RUBRIC_VERSION_UNCHANGED));
    verify(packs, never()).nextVersion(any(), any(), any());
    verify(goldenSets, never()).createPreparedDraft(any(), any(), any(), any());
  }

  @Test
  void withABaseOnlyTheCaseScoresDifferingIsEnoughToSaveTheVersion() {
    stubHappyPath();
    UUID base = UUID.randomUUID();
    UUID next = UUID.randomUUID();
    when(packs.get(COURSE, base)).thenReturn(pack(base, "Rúbrica 1", "PUBLISHED", 1, savedDims("No lo logra")));
    stubBaseGoldenSet(base, 35);
    when(packs.nextVersion(COURSE, base, ACTOR)).thenReturn(pack(next, "Rúbrica 1", "DRAFT", 2));
    when(packs.update(eq(COURSE), eq(next), eq(1L), any(), eq(ACTOR)))
        .thenReturn(pack(next, "Rúbrica 1", "DRAFT", 2));
    when(goldenSets.createPreparedDraft(eq(COURSE), eq("Rúbrica 1 · v2"), any(), eq(ACTOR)))
        .thenReturn(new CourseGoldenSetVersion(GOLDEN, UUID.randomUUID(), 1, "DRAFT", null));

    assertThat(service.confirm(manual(null, base, null), ACTOR).rubricVersionId()).isEqualTo(next);
  }

  @Test
  void withABaseWhoseLevelsChangedTheVersionIsSavedEvenWithTheSameCases() {
    stubHappyPath();
    UUID base = UUID.randomUUID();
    UUID next = UUID.randomUUID();
    when(packs.get(COURSE, base)).thenReturn(pack(base, "Rúbrica 1", "PUBLISHED", 1, savedDims("Otro nivel bajo")));
    stubBaseGoldenSet(base, 30);
    when(packs.nextVersion(COURSE, base, ACTOR)).thenReturn(pack(next, "Rúbrica 1", "DRAFT", 2));
    when(packs.update(eq(COURSE), eq(next), eq(1L), any(), eq(ACTOR)))
        .thenReturn(pack(next, "Rúbrica 1", "DRAFT", 2));
    when(goldenSets.createPreparedDraft(eq(COURSE), eq("Rúbrica 1 · v2"), any(), eq(ACTOR)))
        .thenReturn(new CourseGoldenSetVersion(GOLDEN, UUID.randomUUID(), 1, "DRAFT", null));

    assertThat(service.confirm(manual(null, base, null), ACTOR).rubricVersionId()).isEqualTo(next);
  }

  /** El golden set publicado de la base, con tres casos como los de {@code bundle(3)}. */
  private void stubBaseGoldenSet(UUID base, int autonomiaScore) {
    UUID goldenId = UUID.randomUUID();
    when(goldenSets.list(COURSE)).thenReturn(List.of(new CourseGoldenSetView(goldenId, UUID.randomUUID(), "g", 1,
        "PUBLISHED", null, List.of(), null, null, base, List.of("autonomia", "claridad"))));
    var cases = new java.util.ArrayList<GoldenSetDetail.CaseItem>();
    for (int i = 0; i < 3; i++) {
      var item = BundleFixtures.goldenCase(i);
      item.with("reference_scores").put("autonomia", autonomiaScore);
      cases.add(new GoldenSetDetail.CaseItem(UUID.randomUUID(), i, item.get("transcript"),
          item.get("reference_scores"), null, null, "TEACHER", "APPROVED", item.get("score_justifications"),
          null, null, null));
    }
    when(goldenSets.get(COURSE, goldenId)).thenReturn(new GoldenSetDetail(goldenId, UUID.randomUUID(), "g", 1,
        "PUBLISHED", null, cases));
  }

  @Test
  void aBaseThatIsNotPublishedOrNotOfTheCourseStopsEverything() {
    when(lookup.findByIdempotencyKey(COURSE, KEY)).thenReturn(Optional.empty());
    UUID base = UUID.randomUUID();
    when(packs.get(COURSE, base)).thenThrow(new ar.edu.utn.frc.tup.piv.llm.application.exception
        .ResourceNotFoundException("no"));
    assertThatThrownBy(() -> service.confirm(manual(null, base, null), ACTOR))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException.class);

    UUID draft = UUID.randomUUID();
    when(packs.get(COURSE, draft)).thenReturn(pack(draft, "R", "DRAFT", 1));
    when(packs.nextVersion(COURSE, draft, ACTOR)).thenThrow(CatalogCodes.resourceConflict(
        CatalogCodes.LLM_VERSION_SOURCE_NOT_PUBLISHED, "no", "rubricPack"));
    assertThatThrownBy(() -> service.confirm(manual(null, draft, null), ACTOR))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_VERSION_SOURCE_NOT_PUBLISHED));
    verifyNoInteractions(goldenSets, calibrations);
  }

  @Test
  void thePickedModelIsCheckedFirstAndCalibratesTheRun() {
    stubHappyPath();
    UUID model = UUID.randomUUID();
    var queued = calibrations.startRun(COURSE, DRAFT, KEY, ACTOR, null);
    when(calibrations.startRun(COURSE, DRAFT, KEY, ACTOR, model)).thenReturn(queued);

    var done = service.confirm(request(UserPromptBuilder.build(drafts(), 3)), model, ACTOR);

    assertThat(done.calibrationRunId()).isEqualTo(RUN);
    var order = inOrder(calibrations, goldenSets);
    order.verify(calibrations).requireCandidate(COURSE, model);
    order.verify(goldenSets).createPreparedDraft(eq(COURSE), eq("Rúbrica 1"), any(), eq(ACTOR));
    order.verify(calibrations).startRun(COURSE, DRAFT, KEY, ACTOR, model);
  }

  @Test
  void aPickedModelThatIsNotACandidateCreatesNothing() {
    when(lookup.findByIdempotencyKey(COURSE, KEY)).thenReturn(Optional.empty());
    UUID model = UUID.randomUUID();
    when(calibrations.requireCandidate(COURSE, model)).thenThrow(
        CatalogCodes.unprocessable("no", "deployment_id", CatalogCodes.VALIDATION_INVALID_VALUE, java.util.Map.of()));

    assertThatThrownBy(() -> service.confirm(request(UserPromptBuilder.build(drafts(), 3)), model, ACTOR))
        .isInstanceOfSatisfying(CodedException.class, e -> assertThat(e.errors()).hasSize(1));

    verifyNoInteractions(packs, goldenSets, prompts, guard, locks);
    verify(calibrations, never()).create(any(), any(), anyString(), any(), any());
  }

  @Test
  void withoutAPickedModelTheRunIsStartedWithNone() {
    stubHappyPath();

    service.confirm(request(UserPromptBuilder.build(drafts(), 3)), ACTOR);

    verify(calibrations, never()).requireCandidate(any(), any());
    verify(calibrations).startRun(COURSE, DRAFT, KEY, ACTOR, null);
  }

  private RubricBundleConfirmationService.Confirmation request(String prompt) {
    return new RubricBundleConfirmationService.Confirmation(COURSE, "AI_ASSISTED", target("  Rúbrica 1 "), prompt,
        bundle(3), KEY);
  }

  private void stubHappyPath() {
    when(lookup.findByIdempotencyKey(COURSE, KEY)).thenReturn(Optional.empty());
    var pack = mock(CourseRubricPackService.PackVersion.class);
    when(pack.id()).thenReturn(PACK);
    when(packs.create(eq(COURSE), any(), eq(ACTOR))).thenReturn(pack);
    when(goldenSets.createPreparedDraft(eq(COURSE), eq("Rúbrica 1"), any(), eq(ACTOR)))
        .thenReturn(new CourseGoldenSetVersion(GOLDEN, UUID.randomUUID(), 1, "DRAFT", null));
    when(prompts.approve(eq(COURSE), any())).thenReturn(true);
    var draft = mock(CalibrationDraft.class);
    when(draft.draftId()).thenReturn(DRAFT);
    when(calibrations.create(eq(COURSE), eq(null), anyString(), any(), eq(ACTOR))).thenReturn(draft);
    var run = mock(CalibrationDraftRun.class);
    when(run.id()).thenReturn(RUN);
    when(run.state()).thenReturn("QUEUED");
    when(calibrations.startRun(COURSE, DRAFT, KEY, ACTOR, null)).thenReturn(run);
  }

  @Test
  void createsGoldenSetFirstThenThePackAndQueuesTheCalibration() {
    stubHappyPath();
    String prompt = UserPromptBuilder.build(drafts(), 3);

    var done = service.confirm(request(prompt), ACTOR);

    assertThat(done).isEqualTo(new RubricBundleConfirmationService.Confirmed(PACK, GOLDEN, RUN, "QUEUED"));
    var order = inOrder(guard, packs, goldenSets, prompts, calibrations);
    order.verify(guard).requireCalibration(COURSE, AiCallDomain.PLATFORM);
    order.verify(packs).create(eq(COURSE), any(), eq(ACTOR));
    order.verify(goldenSets).createPreparedDraft(eq(COURSE), eq("Rúbrica 1"),
        eq(new CourseGoldenSetService.PreparedFor(PACK, List.of("autonomia", "claridad"))), eq(ACTOR));
    order.verify(goldenSets, times(3)).addCase(eq(COURSE), eq(GOLDEN), any(GoldenSetCaseInput.class), eq(ACTOR));
    order.verify(goldenSets).publish(COURSE, GOLDEN, ACTOR);
    order.verify(prompts).approve(eq(COURSE), any());
    order.verify(packs).publish(COURSE, PACK, GOLDEN, ACTOR);
    order.verify(calibrations).startRun(COURSE, DRAFT, KEY, ACTOR, null);
    var approved = ArgumentCaptor.forClass(ApprovedDetailedPrompt.class);
    verify(prompts).approve(eq(COURSE), approved.capture());
    assertThat(approved.getValue().origin()).isEqualTo(ApprovedDetailedPrompt.GENERATED);
    assertThat(approved.getValue().generatorVersion()).isEqualTo(UserPromptBuilder.TEMPLATE_VERSION);
    assertThat(approved.getValue().approval().approvedAt()).isEqualTo(NOW);
    var cases = ArgumentCaptor.forClass(GoldenSetCaseInput.class);
    verify(goldenSets, times(3)).addCase(eq(COURSE), eq(GOLDEN), cases.capture(), eq(ACTOR));
    assertThat(cases.getValue().transcript().get(0).get("role").asText()).isEqualTo("STUDENT");
    assertThat(cases.getValue().referenceScores().get("claridad").asInt()).isEqualTo(40);
    assertThat(cases.getValue().metadata().get("origin").asText()).isEqualTo("AI_ASSISTED");
  }

  @Test
  void anEditedPromptIsStoredAsEdited() {
    stubHappyPath();

    service.confirm(request("Evaluá solo la autonomía, con criterio estricto."), ACTOR);

    var approved = ArgumentCaptor.forClass(ApprovedDetailedPrompt.class);
    verify(prompts).approve(eq(COURSE), approved.capture());
    assertThat(approved.getValue().origin()).isEqualTo(ApprovedDetailedPrompt.EDITED);
  }

  @Test
  void theSameKeyReturnsWhatWasAlreadyCreated() {
    when(lookup.findByIdempotencyKey(COURSE, KEY)).thenReturn(Optional.of(
        new RubricConfirmationLookupPort.ConfirmedRun(RUN, PACK, GOLDEN, "RUNNING", true, false)));

    var done = service.confirm(request("x"), ACTOR);

    assertThat(done).isEqualTo(new RubricBundleConfirmationService.Confirmed(PACK, GOLDEN, RUN, "RUNNING"));
    var order = inOrder(lookup);
    order.verify(lookup).lockKey(COURSE, KEY);
    order.verify(lookup).findByIdempotencyKey(COURSE, KEY);
    verifyNoInteractions(packs, goldenSets, prompts, calibrations, guard);
  }

  @Test
  void blockedTeacherCanReplayButCannotCreateAnAssistedConfirmation() {
    var owner = new ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJob.Owner(COURSE, ACTOR.delegatedUserId());
    org.mockito.Mockito.doThrow(new AuthoringBlockedException(NOW, 60)).when(locks).requireUnblocked(owner);
    when(lookup.findByIdempotencyKey(COURSE, KEY)).thenReturn(Optional.of(
        new RubricConfirmationLookupPort.ConfirmedRun(RUN, PACK, GOLDEN, "RUNNING", true, false)), Optional.empty());

    assertThat(service.confirm(request("x"), ACTOR).calibrationRunId()).isEqualTo(RUN);
    assertThatThrownBy(() -> service.confirm(request("x"), ACTOR)).isInstanceOf(AuthoringBlockedException.class);
  }
  @Test
  void aKeyUsedByAnotherCalibrationRunIsRejected() {
    when(lookup.findByIdempotencyKey(COURSE, KEY)).thenReturn(Optional.of(
        new RubricConfirmationLookupPort.ConfirmedRun(RUN, PACK, GOLDEN, "COMPLETED", false, false)));

    assertThatThrownBy(() -> service.confirm(request("x"), ACTOR))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_IDEMPOTENCY_KEY_REUSED));
    verifyNoInteractions(packs, goldenSets, prompts, calibrations, guard);
  }

  @Test
  void rejectsBadFieldsBeforeCreatingAnything() {
    when(lookup.findByIdempotencyKey(COURSE, KEY)).thenReturn(Optional.empty());
    for (var bad : List.of(
        new RubricBundleConfirmationService.Confirmation(COURSE, "OTRO", target("n"), "p", bundle(3), KEY),
        new RubricBundleConfirmationService.Confirmation(COURSE, null, target("n"), "p", bundle(3), KEY),
        new RubricBundleConfirmationService.Confirmation(COURSE, "EXTERNAL_AI", target(" "), "p", bundle(3), KEY),
        new RubricBundleConfirmationService.Confirmation(COURSE, "EXTERNAL_AI", target(null), "p", bundle(3), KEY),
        new RubricBundleConfirmationService.Confirmation(COURSE, "EXTERNAL_AI", target("x".repeat(161)), "p", bundle(3), KEY),
        new RubricBundleConfirmationService.Confirmation(COURSE, "EXTERNAL_AI", target("n"), " ", bundle(3), KEY))) {
      assertThatThrownBy(() -> service.confirm(bad, ACTOR)).isInstanceOf(CodedException.class);
    }
    assertThatThrownBy(() -> service.confirm(new RubricBundleConfirmationService.Confirmation(COURSE,
        "EXTERNAL_AI", target("n"), "p", bundle(2), KEY), ACTOR)).isInstanceOf(InvalidRubricBundleException.class);
    assertThatThrownBy(() -> service.confirm(manual("n", null, "x".repeat(4001)), ACTOR))
        .isInstanceOf(CodedException.class);
    assertThatThrownBy(() -> service.confirm(new RubricBundleConfirmationService.Confirmation(COURSE,
        "EXTERNAL_AI", null, "p", bundle(3), KEY), ACTOR)).isInstanceOf(CodedException.class);
    verifyNoInteractions(packs, goldenSets, prompts, calibrations, guard);
  }

  @Test
  void aPackThatLeftDraftStopsBeforePublishing() {
    stubHappyPath();
    when(prompts.approve(eq(COURSE), any())).thenReturn(false);

    assertThatThrownBy(() -> service.confirm(request("p"), ACTOR)).isInstanceOf(CodedException.class);
    verify(packs, never()).publish(any(), any(), any(), any());
    verify(calibrations, never()).startRun(any(), any(), any(), any());
  }
}
