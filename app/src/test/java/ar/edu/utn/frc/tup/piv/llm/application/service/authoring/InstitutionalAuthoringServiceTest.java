package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import static ar.edu.utn.frc.tup.piv.llm.application.service.authoring.BundleFixtures.bundle;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InstitutionalCalibrationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InstitutionalCalibrationPort.StartedRun;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InstitutionalRubricPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RubricConfirmationLookupPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.PlatformGoldenSetService;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJob;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidRubricBundleException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.PlatformAuthoringScope;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.CourseGoldenSetVersion;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetCaseInput;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentCaptor;

/** Lo que arma el admin: plantilla y golden set institucionales, perfil y corrida. */
class InstitutionalAuthoringServiceTest {
  private static final UUID KEY = UUID.randomUUID();
  private static final UUID RUBRIC = UUID.randomUUID();
  private static final UUID GOLDEN = UUID.randomUUID();
  private static final UUID RUN = UUID.randomUUID();
  private static final UUID BASE = UUID.randomUUID();
  private static final List<String> KEYS = List.of("autonomia", "claridad");
  private static final CallerIdentity ACTOR = new CallerIdentity("bff", UUID.randomUUID(), "req", null, true);

  private final InstitutionalRubricPort rubrics = mock(InstitutionalRubricPort.class);
  private final PlatformGoldenSetService goldenSets = mock(PlatformGoldenSetService.class);
  private final InstitutionalCalibrationPort calibration = mock(InstitutionalCalibrationPort.class);
  private final RubricConfirmationLookupPort keys = mock(RubricConfirmationLookupPort.class);
  private final AuthoringLockService locks = mock(AuthoringLockService.class);
  private final InstitutionalAuthoringService service =
      new InstitutionalAuthoringService(rubrics, goldenSets, calibration, keys, locks);

  private static RubricBundleConfirmationService.Confirmation bundleRequest(String origin, String name, UUID base) {
    return new RubricBundleConfirmationService.Confirmation(PlatformAuthoringScope.ID, origin,
        new RubricBundleConfirmationService.Target(name, base), "Evaluá la autonomía con criterio estricto.",
        bundle(3), KEY);
  }

  private static GoldenSetConfirmationService.Confirmation casesRequest(String origin, int cases) {
    return new GoldenSetConfirmationService.Confirmation(PlatformAuthoringScope.ID, RUBRIC, origin, "Casos",
        bundle(cases).get("golden_cases"), KEY);
  }

  private void stubCalibration() {
    when(calibration.findByKey(KEY)).thenReturn(Optional.empty());
    when(goldenSets.createPreparedDraft(any(), eq(RUBRIC), eq(KEYS), any()))
        .thenReturn(new CourseGoldenSetVersion(GOLDEN, UUID.randomUUID(), 1, "DRAFT", null));
    when(calibration.start(eq(GOLDEN), eq(RUBRIC), eq(KEY), anyString(), eq(ACTOR.delegatedUserId())))
        .thenReturn(new StartedRun(RUN, RUBRIC, GOLDEN, "QUEUED"));
  }

  @Test
  void aNewTemplatePublishesEverythingAndStartsTheRunWithoutTouchingTheProfile() {
    stubCalibration();
    when(rubrics.createPublished(any(), eq(ACTOR.delegatedUserId())))
        .thenReturn(new InstitutionalRubricPort.Saved(RUBRIC, "Institucional", 1));

    var done = service.confirmBundle(bundleRequest("MANUAL", " Institucional ", null), ACTOR);

    assertThat(done.rubricVersionId()).isEqualTo(RUBRIC);
    assertThat(done.goldenSetVersionId()).isEqualTo(GOLDEN);
    assertThat(done.calibrationRunId()).isEqualTo(RUN);
    var content = ArgumentCaptor.forClass(InstitutionalRubricPort.Content.class);
    verify(rubrics).createPublished(content.capture(), eq(ACTOR.delegatedUserId()));
    assertThat(content.getValue().name()).isEqualTo("Institucional");
    assertThat(content.getValue().dimensions()).extracting(d -> d.key()).isEqualTo(KEYS);
    var order = inOrder(keys, goldenSets, calibration);
    order.verify(keys).lockKey(PlatformAuthoringScope.ID, KEY);
    order.verify(goldenSets).createPreparedDraft("Institucional", RUBRIC, KEYS, ACTOR);
    order.verify(goldenSets, times(3)).addPreparedCase(eq(GOLDEN), eq(KEYS), any(), eq(ACTOR));
    order.verify(goldenSets).publish(GOLDEN, ACTOR);
    order.verify(calibration).start(eq(GOLDEN), eq(RUBRIC), eq(KEY), anyString(), eq(ACTOR.delegatedUserId()));
    verifyNoInteractions(locks);
  }

  @Test
  void theSameKeyReturnsWhatItCreatedWithoutCreatingAgain() {
    when(calibration.findByKey(KEY)).thenReturn(Optional.of(new StartedRun(RUN, RUBRIC, GOLDEN, "RUNNING")));
    when(rubrics.publishedKeys(RUBRIC)).thenReturn(Optional.of(KEYS));
    when(rubrics.publishedName(RUBRIC)).thenReturn(Optional.of("Institucional"));

    var done = service.confirmBundle(bundleRequest("MANUAL", "Institucional", null), ACTOR);

    assertThat(done.calibrationRunId()).isEqualTo(RUN);
    assertThat(done.state()).isEqualTo("RUNNING");
    verify(rubrics, never()).createPublished(any(), any());
    verifyNoInteractions(goldenSets);
  }

  @Test
  void aKeyReusedForAnotherBundleIs409() {
    when(calibration.findByKey(KEY)).thenReturn(Optional.of(new StartedRun(RUN, RUBRIC, GOLDEN, "RUNNING")));
    when(rubrics.publishedKeys(RUBRIC)).thenReturn(Optional.of(List.of("otra")));
    assertThatThrownBy(() -> service.confirmBundle(bundleRequest("MANUAL", "Institucional", null), ACTOR))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_IDEMPOTENCY_KEY_REUSED));

    when(rubrics.publishedKeys(RUBRIC)).thenReturn(Optional.empty());
    assertThatThrownBy(() -> service.confirmBundle(bundleRequest("MANUAL", "Institucional", null), ACTOR))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_IDEMPOTENCY_KEY_REUSED));

    when(rubrics.publishedKeys(RUBRIC)).thenReturn(Optional.of(KEYS));
    when(rubrics.publishedName(RUBRIC)).thenReturn(Optional.of("Otro nombre"));
    assertThatThrownBy(() -> service.confirmBundle(bundleRequest("MANUAL", "Institucional", null), ACTOR))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_IDEMPOTENCY_KEY_REUSED));
    verify(rubrics, never()).createPublished(any(), any());
    verifyNoInteractions(goldenSets);
  }

  @Test
  void casesForATemplateThatIsNotTheCurrentProfileAre409AndCreateNothing() {
    when(calibration.findByKey(KEY)).thenReturn(Optional.empty());
    when(calibration.profileRubric()).thenReturn(Optional.of(UUID.randomUUID()));
    assertThatThrownBy(() -> service.confirmGoldenSet(casesRequest("MANUAL", 3), ACTOR))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_INSTITUTIONAL_OFFER_STALE));

    when(calibration.profileRubric()).thenReturn(Optional.empty());
    assertThatThrownBy(() -> service.confirmGoldenSet(casesRequest("MANUAL", 3), ACTOR))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_INSTITUTIONAL_OFFER_STALE));
    verify(calibration, never()).start(any(), any(), any(), any(), any());
    verifyNoInteractions(goldenSets);
  }

  @Test
  void aTakenNameIs409AndCreatesNothing() {
    when(calibration.findByKey(KEY)).thenReturn(Optional.empty());
    when(rubrics.nameTaken("Institucional")).thenReturn(true);

    assertThatThrownBy(() -> service.confirmBundle(bundleRequest("MANUAL", "Institucional", null), ACTOR))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_RUBRIC_NAME_TAKEN));
    verify(rubrics, never()).createPublished(any(), any());
    verifyNoInteractions(goldenSets);
  }

  @Test
  void aBlockedAdminCannotConfirmAnAssistedBundle() {
    when(calibration.findByKey(KEY)).thenReturn(Optional.empty());
    doThrow(new AuthoringBlockedException(java.time.Instant.now(), 3)).when(locks)
        .requireUnblocked(new AuthoringJob.Owner(PlatformAuthoringScope.ID, ACTOR.delegatedUserId()));

    assertThatThrownBy(() -> service.confirmBundle(bundleRequest("AI_ASSISTED", "Institucional", null), ACTOR))
        .isInstanceOf(AuthoringBlockedException.class);
    verifyNoInteractions(rubrics, goldenSets);
  }

  @Test
  void anInvalidBundleCreatesNothing() {
    when(calibration.findByKey(KEY)).thenReturn(Optional.empty());
    var request = new RubricBundleConfirmationService.Confirmation(PlatformAuthoringScope.ID, "MANUAL",
        new RubricBundleConfirmationService.Target("Institucional", null), null, bundle(1), KEY);

    assertThatThrownBy(() -> service.confirmBundle(request, ACTOR)).isInstanceOf(InvalidRubricBundleException.class);
    verifyNoInteractions(rubrics, goldenSets);
  }

  @Test
  void withoutACandidateModelNothingIsWritten() {
    when(calibration.findByKey(KEY)).thenReturn(Optional.empty());
    when(calibration.profileRubric()).thenReturn(Optional.of(RUBRIC));
    when(rubrics.publishedKeys(RUBRIC)).thenReturn(Optional.of(KEYS));
    doThrow(new CodedException(CatalogCodes.LLM_CALIBRATION_TARGET_NOT_SELECTED, "sin candidato"))
        .when(calibration).requireCandidate();

    assertThatThrownBy(() -> service.confirmBundle(bundleRequest("MANUAL", "Institucional", null), ACTOR))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_CALIBRATION_TARGET_NOT_SELECTED));
    assertThatThrownBy(() -> service.confirmGoldenSet(casesRequest("MANUAL", 3), ACTOR))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_CALIBRATION_TARGET_NOT_SELECTED));
    verify(rubrics, never()).createPublished(any(), any());
    verifyNoInteractions(goldenSets);
  }

  @Test
  void theNextVersionKeepsTheFamilyNameAndNamesItsGoldenSet() {
    stubCalibration();
    when(rubrics.createNextPublished(eq(BASE), any(), any()))
        .thenReturn(Optional.of(new InstitutionalRubricPort.Saved(RUBRIC, "Institucional", 2)));

    service.confirmBundle(bundleRequest("EXTERNAL_AI", null, BASE), ACTOR);

    verify(goldenSets).createPreparedDraft("Institucional · v2", RUBRIC, KEYS, ACTOR);
    verify(rubrics, never()).nameTaken(any());
  }

  @Test
  void aLongFamilyNameStillFitsTheGoldenSetNameAndDiffersByVersion() {
    stubCalibration();
    String longName = "N".repeat(160);
    when(rubrics.createNextPublished(eq(BASE), any(), any()))
        .thenReturn(Optional.of(new InstitutionalRubricPort.Saved(RUBRIC, longName, 2)))
        .thenReturn(Optional.of(new InstitutionalRubricPort.Saved(RUBRIC, longName, 3)));

    service.confirmBundle(bundleRequest("EXTERNAL_AI", null, BASE), ACTOR);
    service.confirmBundle(bundleRequest("EXTERNAL_AI", null, BASE), ACTOR);

    var names = ArgumentCaptor.forClass(String.class);
    verify(goldenSets, times(2)).createPreparedDraft(names.capture(), eq(RUBRIC), eq(KEYS),
        eq(ACTOR));
    assertThat(names.getAllValues()).allSatisfy(name -> assertThat(name).hasSize(160));
    assertThat(names.getAllValues().get(0)).endsWith(" \u00b7 v2");
    assertThat(names.getAllValues().get(1)).endsWith(" \u00b7 v3").isNotEqualTo(names.getAllValues().get(0));
  }

  @Test
  void theNextVersionRejectsAnotherNameOrABaseThatIsNotPublished() {
    when(calibration.findByKey(KEY)).thenReturn(Optional.empty());
    when(rubrics.createNextPublished(eq(BASE), any(), any()))
        .thenReturn(Optional.of(new InstitutionalRubricPort.Saved(RUBRIC, "Institucional", 2)));
    assertThatThrownBy(() -> service.confirmBundle(bundleRequest("MANUAL", "Otro", BASE), ACTOR))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isNotEqualTo(CatalogCodes.LLM_VERSION_SOURCE_NOT_PUBLISHED));

    when(rubrics.createNextPublished(eq(BASE), any(), any())).thenReturn(Optional.empty());
    assertThatThrownBy(() -> service.confirmBundle(bundleRequest("MANUAL", null, BASE), ACTOR))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_VERSION_SOURCE_NOT_PUBLISHED));
    verifyNoInteractions(goldenSets);
  }

  @Test
  void newCasesForTheCurrentTemplateRecalibrateIt() {
    stubCalibration();
    when(calibration.profileRubric()).thenReturn(Optional.of(RUBRIC));
    when(rubrics.publishedKeys(RUBRIC)).thenReturn(Optional.of(KEYS));

    var done = service.confirmGoldenSet(casesRequest("MANUAL", 3), ACTOR);

    assertThat(done.goldenSetVersionId()).isEqualTo(GOLDEN);
    assertThat(done.calibrationRunId()).isEqualTo(RUN);
    verify(goldenSets).createPreparedDraft("Casos", RUBRIC, KEYS, ACTOR);
    verify(goldenSets, times(3)).addPreparedCase(eq(GOLDEN), eq(KEYS), any(), eq(ACTOR));
    verify(calibration).start(eq(GOLDEN), eq(RUBRIC), eq(KEY), anyString(), eq(ACTOR.delegatedUserId()));
  }

  @Test
  void newCasesNeedAPublishedTemplateValidCasesAndAKnownOrigin() {
    when(calibration.findByKey(KEY)).thenReturn(Optional.empty());
    when(calibration.profileRubric()).thenReturn(Optional.of(RUBRIC));
    when(rubrics.publishedKeys(RUBRIC)).thenReturn(Optional.empty());
    assertThatThrownBy(() -> service.confirmGoldenSet(casesRequest("MANUAL", 3), ACTOR))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_VERSION_SOURCE_NOT_PUBLISHED));

    when(rubrics.publishedKeys(RUBRIC)).thenReturn(Optional.of(KEYS));
    assertThatThrownBy(() -> service.confirmGoldenSet(casesRequest("MANUAL", 1), ACTOR))
        .isInstanceOf(InvalidRubricBundleException.class);
    assertThatThrownBy(() -> service.confirmGoldenSet(casesRequest("OTHER", 3), ACTOR))
        .isInstanceOf(CodedException.class);
    verify(goldenSets, never()).createPreparedDraft(any(), any(), anyList(), any());
  }

  @Test
  void theAiOriginsAreAcceptedForNewCasesAndRecordedOnEveryCase() {
    for (String origin : List.of("AI_ASSISTED", "EXTERNAL_AI")) {
      stubCalibration();
      when(calibration.profileRubric()).thenReturn(Optional.of(RUBRIC));
      when(rubrics.publishedKeys(RUBRIC)).thenReturn(Optional.of(KEYS));

      assertThat(service.confirmGoldenSet(casesRequest(origin, 3), ACTOR).calibrationRunId()).isEqualTo(RUN);

      var added = ArgumentCaptor.forClass(GoldenSetCaseInput.class);
      verify(goldenSets, times(3)).addPreparedCase(eq(GOLDEN), eq(KEYS), added.capture(), eq(ACTOR));
      assertThat(added.getAllValues()).allSatisfy(
          c -> assertThat(c.metadata().get("origin").asText()).isEqualTo(origin));
      org.mockito.Mockito.clearInvocations(goldenSets);
    }
  }

  @Test
  void aKeyUsedForAnotherTemplateIs409AndTheSameOneReplays() {
    when(calibration.findByKey(KEY)).thenReturn(Optional.of(new StartedRun(RUN, UUID.randomUUID(), GOLDEN, "QUEUED")));
    assertThatThrownBy(() -> service.confirmGoldenSet(casesRequest("MANUAL", 3), ACTOR))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_IDEMPOTENCY_KEY_REUSED));

    when(calibration.findByKey(KEY)).thenReturn(Optional.of(new StartedRun(RUN, RUBRIC, GOLDEN, "QUEUED")));
    assertThat(service.confirmGoldenSet(casesRequest("MANUAL", 3), ACTOR).calibrationRunId()).isEqualTo(RUN);
    verifyNoInteractions(rubrics, goldenSets);
  }

  /** Huella que guardó la primera corrida con ese pedido. */
  private String storedHashOfTheFirstBundle() {
    stubCalibration();
    when(rubrics.createPublished(any(), any()))
        .thenReturn(new InstitutionalRubricPort.Saved(RUBRIC, "Institucional", 1));
    service.confirmBundle(bundleRequest("MANUAL", "Institucional", null), ACTOR);
    var hash = ArgumentCaptor.forClass(String.class);
    verify(calibration).start(eq(GOLDEN), eq(RUBRIC), eq(KEY), hash.capture(), eq(ACTOR.delegatedUserId()));
    return hash.getValue();
  }

  private void replayOf(String storedHash) {
    when(calibration.findByKey(KEY)).thenReturn(Optional.of(new StartedRun(RUN, RUBRIC, GOLDEN, "RUNNING")));
    when(calibration.requestHash(KEY)).thenReturn(Optional.ofNullable(storedHash));
    when(rubrics.publishedKeys(RUBRIC)).thenReturn(Optional.of(KEYS));
    when(rubrics.publishedName(RUBRIC)).thenReturn(Optional.of("Institucional"));
  }

  @Test
  void theSameKeyWithTheSameBundleReplaysEvenIfTheJsonKeysComeInAnotherOrder() {
    String stored = storedHashOfTheFirstBundle();
    replayOf(stored);
    var reordered = bundleRequest("MANUAL", "Institucional", null);
    assertThat(service.confirmBundle(reordered, ACTOR).calibrationRunId()).isEqualTo(RUN);

    var shuffled = (com.fasterxml.jackson.databind.node.ObjectNode) bundle(3).deepCopy();
    var fields = new java.util.ArrayList<String>();
    shuffled.fieldNames().forEachRemaining(fields::add);
    var inverted = BundleFixtures.MAPPER.createObjectNode();
    java.util.Collections.reverse(fields);
    fields.forEach(name -> inverted.set(name, shuffled.get(name)));
    var again = new RubricBundleConfirmationService.Confirmation(PlatformAuthoringScope.ID, "MANUAL",
        new RubricBundleConfirmationService.Target("Institucional", null),
        "Evaluá la autonomía con criterio estricto.", inverted, KEY);
    assertThat(service.confirmBundle(again, ACTOR).calibrationRunId()).isEqualTo(RUN);
  }

  @Test
  void theSameKeyWithAnotherPromptOrOtherCasesIs409() {
    String stored = storedHashOfTheFirstBundle();
    replayOf(stored);
    var otherPrompt = new RubricBundleConfirmationService.Confirmation(PlatformAuthoringScope.ID, "MANUAL",
        new RubricBundleConfirmationService.Target("Institucional", null),
        "Evaluá la claridad con criterio laxo.", bundle(3), KEY);
    assertThatThrownBy(() -> service.confirmBundle(otherPrompt, ACTOR))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_IDEMPOTENCY_KEY_REUSED));
    var otherCases = new RubricBundleConfirmationService.Confirmation(PlatformAuthoringScope.ID, "MANUAL",
        new RubricBundleConfirmationService.Target("Institucional", null),
        "Evaluá la autonomía con criterio estricto.", bundle(4), KEY);
    assertThatThrownBy(() -> service.confirmBundle(otherCases, ACTOR))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_IDEMPOTENCY_KEY_REUSED));
  }

  @Test
  void aRunFromBeforeTheFingerprintIsComparedOnlyByItsKeysAndName() {
    replayOf(null);
    assertThat(service.confirmBundle(bundleRequest("MANUAL", "Institucional", null), ACTOR).calibrationRunId())
        .isEqualTo(RUN);
  }

  @Test
  void theSameKeyWithOtherCasesForTheSameTemplateIs409AndTheSameOnesReplay() {
    stubCalibration();
    when(calibration.profileRubric()).thenReturn(Optional.of(RUBRIC));
    when(rubrics.publishedKeys(RUBRIC)).thenReturn(Optional.of(KEYS));
    service.confirmGoldenSet(casesRequest("MANUAL", 3), ACTOR);
    var hash = ArgumentCaptor.forClass(String.class);
    verify(calibration).start(eq(GOLDEN), eq(RUBRIC), eq(KEY), hash.capture(), eq(ACTOR.delegatedUserId()));

    when(calibration.findByKey(KEY)).thenReturn(Optional.of(new StartedRun(RUN, RUBRIC, GOLDEN, "QUEUED")));
    when(calibration.requestHash(KEY)).thenReturn(Optional.of(hash.getValue()));
    assertThat(service.confirmGoldenSet(casesRequest("MANUAL", 3), ACTOR).calibrationRunId()).isEqualTo(RUN);
    assertThatThrownBy(() -> service.confirmGoldenSet(casesRequest("MANUAL", 4), ACTOR))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_IDEMPOTENCY_KEY_REUSED));
  }

  @Test
  void casesCanGoToTheTemplateOfTheLatestRunWhenItsFirstRunFailedAndNothingIsTheProfileYet() {
    stubCalibration();
    when(calibration.profileRubric()).thenReturn(Optional.empty());
    when(calibration.latestRunRubric()).thenReturn(Optional.of(RUBRIC));
    when(rubrics.publishedKeys(RUBRIC)).thenReturn(Optional.of(KEYS));

    assertThat(service.confirmGoldenSet(casesRequest("MANUAL", 3), ACTOR).calibrationRunId()).isEqualTo(RUN);
  }

  @Test
  void casesForATemplateThatIsNeitherTheProfileNorTheLatestRunAre409WithTheProfileAsHint() {
    UUID profile = UUID.randomUUID();
    when(calibration.findByKey(KEY)).thenReturn(Optional.empty());
    when(calibration.profileRubric()).thenReturn(Optional.of(profile));
    when(calibration.latestRunRubric()).thenReturn(Optional.of(UUID.randomUUID()));

    assertThatThrownBy(() -> service.confirmGoldenSet(casesRequest("MANUAL", 3), ACTOR))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_INSTITUTIONAL_OFFER_STALE));
    verifyNoInteractions(goldenSets);
  }
}
