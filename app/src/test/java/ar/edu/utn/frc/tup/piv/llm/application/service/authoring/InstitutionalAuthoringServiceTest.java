package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import static ar.edu.utn.frc.tup.piv.llm.application.service.authoring.BundleFixtures.bundle;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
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
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.DimensionDraft;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidRubricBundleException;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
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
  private static final java.time.Clock CLOCK =
      java.time.Clock.fixed(java.time.Instant.parse("2026-11-08T12:00:00Z"), java.time.ZoneOffset.UTC);
  private ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext.Binding institutionalOwner;

  @org.junit.jupiter.api.BeforeEach
  void bindInstitutionalOwner() {
    institutionalOwner = new ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext()
        .bindOrganization(TestOrganization.ID);
  }

  @org.junit.jupiter.api.AfterEach
  void unbindInstitutionalOwner() {
    institutionalOwner.close();
  }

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
      new InstitutionalAuthoringService(rubrics, goldenSets, calibration, keys, locks, CLOCK);

  private RubricBundleConfirmationService.Confirmed confirmBundle(
      RubricBundleConfirmationService.Confirmation request, CallerIdentity actor) {
    return service.confirmBundle(request, null, actor);
  }

  private GoldenSetConfirmationService.Confirmed confirmGoldenSet(
      GoldenSetConfirmationService.Confirmation request, CallerIdentity actor) {
    return service.confirmGoldenSet(request, null, actor);
  }

  private static RubricBundleConfirmationService.Confirmation bundleRequest(String origin, String name, UUID base) {
    return new RubricBundleConfirmationService.Confirmation(TestOrganization.ID, origin,
        new RubricBundleConfirmationService.Target(name, base), "Evaluá la autonomía con criterio estricto.",
        bundle(3), KEY);
  }

  private static GoldenSetConfirmationService.Confirmation casesRequest(String origin, int cases) {
    return new GoldenSetConfirmationService.Confirmation(TestOrganization.ID, RUBRIC, origin, "Casos",
        bundle(cases).get("golden_cases"), KEY);
  }

  private void stubCalibration() {
    when(calibration.findByKey(KEY)).thenReturn(Optional.empty());
    when(goldenSets.createPreparedDraft(any(), eq(RUBRIC), eq(KEYS), any()))
        .thenReturn(new CourseGoldenSetVersion(GOLDEN, UUID.randomUUID(), 1, "DRAFT", null));
    when(calibration.start(eq(GOLDEN), eq(RUBRIC), eq(KEY), anyString(), eq(ACTOR.delegatedUserId()), any()))
        .thenReturn(new StartedRun(RUN, RUBRIC, GOLDEN, "QUEUED"));
  }

@Test
  void aManualTemplateWithoutPromptApprovesNoDetailedPrompt() {
    stubCalibration();
    when(rubrics.createPublished(any(), eq(ACTOR.delegatedUserId())))
        .thenReturn(new InstitutionalRubricPort.Saved(RUBRIC, "Institucional", 1));
    var request = bundleRequest("MANUAL", "Institucional", null);

    confirmBundle(new RubricBundleConfirmationService.Confirmation(request.courseId(), request.origin(),
        request.target(), null, request.bundle(), request.idempotencyKey()), ACTOR);

    var content = ArgumentCaptor.forClass(InstitutionalRubricPort.Content.class);
    verify(rubrics).createPublished(content.capture(), eq(ACTOR.delegatedUserId()));
    assertThat(content.getValue().detailed()).isNull();
  }

  @Test
  void aNewTemplatePublishesEverythingAndStartsTheRunWithoutTouchingTheProfile() {
    stubCalibration();
    when(rubrics.createPublished(any(), eq(ACTOR.delegatedUserId())))
        .thenReturn(new InstitutionalRubricPort.Saved(RUBRIC, "Institucional", 1));

    var done = confirmBundle(bundleRequest("MANUAL", " Institucional ", null), ACTOR);

    assertThat(done.rubricVersionId()).isEqualTo(RUBRIC);
    assertThat(done.goldenSetVersionId()).isEqualTo(GOLDEN);
    assertThat(done.calibrationRunId()).isEqualTo(RUN);
    var content = ArgumentCaptor.forClass(InstitutionalRubricPort.Content.class);
    verify(rubrics).createPublished(content.capture(), eq(ACTOR.delegatedUserId()));
    assertThat(content.getValue().name()).isEqualTo("Institucional");
    assertThat(content.getValue().dimensions()).extracting(d -> d.key()).isEqualTo(KEYS);
    assertThat(content.getValue().detailed()).isEqualTo(
        new InstitutionalRubricPort.Detailed("EDITED", null, CLOCK.instant()));
    var order = inOrder(keys, goldenSets, calibration);
    order.verify(keys).lockKey(TestOrganization.ID, KEY);
    order.verify(goldenSets).createPreparedDraft("Institucional", RUBRIC, KEYS, ACTOR);
    order.verify(goldenSets, times(3)).addPreparedCase(eq(GOLDEN), eq(KEYS), any(), eq(ACTOR));
    order.verify(goldenSets).publish(GOLDEN, ACTOR);
    order.verify(calibration).start(eq(GOLDEN), eq(RUBRIC), eq(KEY), anyString(), eq(ACTOR.delegatedUserId()), isNull());
    verifyNoInteractions(locks);
  }

  @Test
  void theSameKeyReturnsWhatItCreatedWithoutCreatingAgain() {
    when(calibration.findByKey(KEY)).thenReturn(Optional.of(new StartedRun(RUN, RUBRIC, GOLDEN, "RUNNING")));
    when(rubrics.publishedKeys(RUBRIC)).thenReturn(Optional.of(KEYS));
    when(rubrics.publishedName(RUBRIC)).thenReturn(Optional.of("Institucional"));

    var done = confirmBundle(bundleRequest("MANUAL", "Institucional", null), ACTOR);

    assertThat(done.calibrationRunId()).isEqualTo(RUN);
    assertThat(done.state()).isEqualTo("RUNNING");
    verify(rubrics, never()).createPublished(any(), any());
    verifyNoInteractions(goldenSets);
  }

  @Test
  void aKeyReusedForAnotherBundleIs409() {
    when(calibration.findByKey(KEY)).thenReturn(Optional.of(new StartedRun(RUN, RUBRIC, GOLDEN, "RUNNING")));
    when(rubrics.publishedKeys(RUBRIC)).thenReturn(Optional.of(List.of("otra")));
    assertThatThrownBy(() -> confirmBundle(bundleRequest("MANUAL", "Institucional", null), ACTOR))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_IDEMPOTENCY_KEY_REUSED));

    when(rubrics.publishedKeys(RUBRIC)).thenReturn(Optional.empty());
    assertThatThrownBy(() -> confirmBundle(bundleRequest("MANUAL", "Institucional", null), ACTOR))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_IDEMPOTENCY_KEY_REUSED));

    when(rubrics.publishedKeys(RUBRIC)).thenReturn(Optional.of(KEYS));
    when(rubrics.publishedName(RUBRIC)).thenReturn(Optional.of("Otro nombre"));
    assertThatThrownBy(() -> confirmBundle(bundleRequest("MANUAL", "Institucional", null), ACTOR))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_IDEMPOTENCY_KEY_REUSED));
    verify(rubrics, never()).createPublished(any(), any());
    verifyNoInteractions(goldenSets);
  }

  @Test
  void casesForATemplateThatIsNotTheCurrentProfileAre409AndCreateNothing() {
    when(calibration.findByKey(KEY)).thenReturn(Optional.empty());
    when(calibration.profileRubric()).thenReturn(Optional.of(UUID.randomUUID()));
    assertThatThrownBy(() -> confirmGoldenSet(casesRequest("MANUAL", 3), ACTOR))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_INSTITUTIONAL_OFFER_STALE));

    when(calibration.profileRubric()).thenReturn(Optional.empty());
    assertThatThrownBy(() -> confirmGoldenSet(casesRequest("MANUAL", 3), ACTOR))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_INSTITUTIONAL_OFFER_STALE));
    verify(calibration, never()).start(any(), any(), any(), any(), any(), any());
    verifyNoInteractions(goldenSets);
  }

  @Test
  void aTakenNameIs409AndCreatesNothing() {
    when(calibration.findByKey(KEY)).thenReturn(Optional.empty());
    when(rubrics.nameTaken("Institucional")).thenReturn(true);

    assertThatThrownBy(() -> confirmBundle(bundleRequest("MANUAL", "Institucional", null), ACTOR))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_RUBRIC_NAME_TAKEN));
    verify(rubrics, never()).createPublished(any(), any());
    verifyNoInteractions(goldenSets);
  }

  @Test
  void aBlockedAdminCannotConfirmAnAssistedBundle() {
    when(calibration.findByKey(KEY)).thenReturn(Optional.empty());
    doThrow(new AuthoringBlockedException(java.time.Instant.now(), 3)).when(locks)
        .requireUnblocked(new AuthoringJob.Owner(TestOrganization.ID, ACTOR.delegatedUserId()));

    assertThatThrownBy(() -> confirmBundle(bundleRequest("AI_ASSISTED", "Institucional", null), ACTOR))
        .isInstanceOf(AuthoringBlockedException.class);
    verifyNoInteractions(rubrics, goldenSets);
  }

  @Test
  void anInvalidBundleCreatesNothing() {
    when(calibration.findByKey(KEY)).thenReturn(Optional.empty());
    var request = new RubricBundleConfirmationService.Confirmation(TestOrganization.ID, "MANUAL",
        new RubricBundleConfirmationService.Target("Institucional", null), null, bundle(1), KEY);

    assertThatThrownBy(() -> confirmBundle(request, ACTOR)).isInstanceOf(InvalidRubricBundleException.class);
    verifyNoInteractions(rubrics, goldenSets);
  }

  @Test
  void aPickedModelIsCheckedAndUsedToStartTheRunInsteadOfTheGlobalTarget() {
    UUID picked = UUID.randomUUID();
    stubCalibration();
    when(calibration.profileRubric()).thenReturn(Optional.of(RUBRIC));
    when(rubrics.publishedKeys(RUBRIC)).thenReturn(Optional.of(KEYS));
    when(rubrics.createPublished(any(), any())).thenReturn(new InstitutionalRubricPort.Saved(RUBRIC, "Institucional", 1));

    service.confirmBundle(bundleRequest("MANUAL", "Institucional", null), picked, ACTOR);
    service.confirmGoldenSet(casesRequest("MANUAL", 3), picked, ACTOR);

    verify(calibration, times(2)).requireCandidate(picked);
    verify(calibration, times(2)).start(eq(GOLDEN), eq(RUBRIC), eq(KEY), anyString(), eq(ACTOR.delegatedUserId()),
        eq(picked));
  }

  @Test
  void aPickedModelThatIsNotACandidateIsRejectedBeforeWritingAnything() {
    UUID picked = UUID.randomUUID();
    when(calibration.findByKey(KEY)).thenReturn(Optional.empty());
    when(calibration.profileRubric()).thenReturn(Optional.of(RUBRIC));
    when(rubrics.publishedKeys(RUBRIC)).thenReturn(Optional.of(KEYS));
    doThrow(CatalogCodes.unprocessable("no es candidato", "deployment_id", CatalogCodes.VALIDATION_INVALID_VALUE,
        java.util.Map.of())).when(calibration).requireCandidate(picked);

    assertThatThrownBy(() -> service.confirmBundle(bundleRequest("MANUAL", "Institucional", null), picked, ACTOR))
        .isInstanceOf(CodedException.class);
    assertThatThrownBy(() -> service.confirmGoldenSet(casesRequest("MANUAL", 3), picked, ACTOR))
        .isInstanceOf(CodedException.class);
    verify(rubrics, never()).createPublished(any(), any());
    verify(calibration, never()).start(any(), any(), any(), any(), any(), any());
  }

  @Test
  void withoutACandidateModelNothingIsWritten() {
    when(calibration.findByKey(KEY)).thenReturn(Optional.empty());
    when(calibration.profileRubric()).thenReturn(Optional.of(RUBRIC));
    when(rubrics.publishedKeys(RUBRIC)).thenReturn(Optional.of(KEYS));
    doThrow(new CodedException(CatalogCodes.LLM_CALIBRATION_TARGET_NOT_SELECTED, "sin candidato"))
        .when(calibration).requireCandidate(any());

    assertThatThrownBy(() -> confirmBundle(bundleRequest("MANUAL", "Institucional", null), ACTOR))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_CALIBRATION_TARGET_NOT_SELECTED));
    assertThatThrownBy(() -> confirmGoldenSet(casesRequest("MANUAL", 3), ACTOR))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_CALIBRATION_TARGET_NOT_SELECTED));
    verify(rubrics, never()).createPublished(any(), any());
    verifyNoInteractions(goldenSets);
  }

  private static RubricBundleConfirmationService.Confirmation withPrompt(String origin, UUID base, String prompt) {
    var request = bundleRequest(origin, base == null ? "Institucional" : null, base);
    return new RubricBundleConfirmationService.Confirmation(request.courseId(), request.origin(), request.target(),
        prompt, request.bundle(), request.idempotencyKey());
  }

  private static String templatePrompt() {
    var bundle = RubricBundleConfirmationService.check(bundleRequest("MANUAL", "Institucional", null)).bundle();
    var drafts = bundle.dimensions().stream()
        .map(d -> new DimensionDraft(d.key(), d.name(), d.weight(), d.description())).toList();
    return UserPromptBuilder.build(drafts, bundle.goldenCases().size());
  }

  private InstitutionalRubricPort.Content savedContent(boolean next) {
    var content = ArgumentCaptor.forClass(InstitutionalRubricPort.Content.class);
    if (next) {
      verify(rubrics).createNextPublished(eq(BASE), content.capture(), any());
    } else {
      verify(rubrics).createPublished(content.capture(), any());
    }
    return content.getValue();
  }

  @Test
  void aPromptLeftAsTheTemplateBuildsItIsGeneratedAndNamesTheTemplate() {
    stubCalibration();
    when(rubrics.createPublished(any(), any())).thenReturn(new InstitutionalRubricPort.Saved(RUBRIC, "Institucional", 1));

    confirmBundle(withPrompt("MANUAL", null, templatePrompt()), ACTOR);

    assertThat(savedContent(false).detailed()).isEqualTo(new InstitutionalRubricPort.Detailed("GENERATED",
        UserPromptBuilder.TEMPLATE_VERSION, CLOCK.instant()));
  }

  @Test
  void anEditedPromptOfAnAssistedFlowKeepsTheTemplateVersionItCameFrom() {
    stubCalibration();
    when(rubrics.createPublished(any(), any())).thenReturn(new InstitutionalRubricPort.Saved(RUBRIC, "Institucional", 1));

    confirmBundle(withPrompt("EXTERNAL_AI", null, "Texto editado por el admin."), ACTOR);

    assertThat(savedContent(false).detailed()).isEqualTo(new InstitutionalRubricPort.Detailed("EDITED",
        UserPromptBuilder.TEMPLATE_VERSION, CLOCK.instant()));
  }

  @Test
  void theNextVersionCarriesItsOwnApprovedPrompt() {
    stubCalibration();
    when(rubrics.createNextPublished(eq(BASE), any(), any()))
        .thenReturn(Optional.of(new InstitutionalRubricPort.Saved(RUBRIC, "Institucional", 2)));

    confirmBundle(withPrompt("MANUAL", BASE, "Criterio de la versión siguiente."), ACTOR);

    assertThat(savedContent(true).detailed())
        .isEqualTo(new InstitutionalRubricPort.Detailed("EDITED", null, CLOCK.instant()));
  }

  @Test
  void theNextVersionKeepsTheFamilyNameAndNamesItsGoldenSet() {
    stubCalibration();
    when(rubrics.createNextPublished(eq(BASE), any(), any()))
        .thenReturn(Optional.of(new InstitutionalRubricPort.Saved(RUBRIC, "Institucional", 2)));

    confirmBundle(bundleRequest("EXTERNAL_AI", null, BASE), ACTOR);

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

    confirmBundle(bundleRequest("EXTERNAL_AI", null, BASE), ACTOR);
    confirmBundle(bundleRequest("EXTERNAL_AI", null, BASE), ACTOR);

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
    assertThatThrownBy(() -> confirmBundle(bundleRequest("MANUAL", "Otro", BASE), ACTOR))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isNotEqualTo(CatalogCodes.LLM_VERSION_SOURCE_NOT_PUBLISHED));

    when(rubrics.createNextPublished(eq(BASE), any(), any())).thenReturn(Optional.empty());
    assertThatThrownBy(() -> confirmBundle(bundleRequest("MANUAL", null, BASE), ACTOR))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_VERSION_SOURCE_NOT_PUBLISHED));
    verifyNoInteractions(goldenSets);
  }

  @Test
  void newCasesForTheCurrentTemplateRecalibrateIt() {
    stubCalibration();
    when(calibration.profileRubric()).thenReturn(Optional.of(RUBRIC));
    when(rubrics.publishedKeys(RUBRIC)).thenReturn(Optional.of(KEYS));

    var done = confirmGoldenSet(casesRequest("MANUAL", 3), ACTOR);

    assertThat(done.goldenSetVersionId()).isEqualTo(GOLDEN);
    assertThat(done.calibrationRunId()).isEqualTo(RUN);
    verify(goldenSets).createPreparedDraft("Casos", RUBRIC, KEYS, ACTOR);
    verify(goldenSets, times(3)).addPreparedCase(eq(GOLDEN), eq(KEYS), any(), eq(ACTOR));
    verify(calibration).start(eq(GOLDEN), eq(RUBRIC), eq(KEY), anyString(), eq(ACTOR.delegatedUserId()), isNull());
  }

  @Test
  void newCasesNeedAPublishedTemplateValidCasesAndAKnownOrigin() {
    when(calibration.findByKey(KEY)).thenReturn(Optional.empty());
    when(calibration.profileRubric()).thenReturn(Optional.of(RUBRIC));
    when(rubrics.publishedKeys(RUBRIC)).thenReturn(Optional.empty());
    assertThatThrownBy(() -> confirmGoldenSet(casesRequest("MANUAL", 3), ACTOR))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_VERSION_SOURCE_NOT_PUBLISHED));

    when(rubrics.publishedKeys(RUBRIC)).thenReturn(Optional.of(KEYS));
    assertThatThrownBy(() -> confirmGoldenSet(casesRequest("MANUAL", 1), ACTOR))
        .isInstanceOf(InvalidRubricBundleException.class);
    assertThatThrownBy(() -> confirmGoldenSet(casesRequest("OTHER", 3), ACTOR))
        .isInstanceOf(CodedException.class);
    verify(goldenSets, never()).createPreparedDraft(any(), any(), anyList(), any());
  }

  @Test
  void theAiOriginsAreAcceptedForNewCasesAndRecordedOnEveryCase() {
    for (String origin : List.of("AI_ASSISTED", "EXTERNAL_AI")) {
      stubCalibration();
      when(calibration.profileRubric()).thenReturn(Optional.of(RUBRIC));
      when(rubrics.publishedKeys(RUBRIC)).thenReturn(Optional.of(KEYS));

      assertThat(confirmGoldenSet(casesRequest(origin, 3), ACTOR).calibrationRunId()).isEqualTo(RUN);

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
    assertThatThrownBy(() -> confirmGoldenSet(casesRequest("MANUAL", 3), ACTOR))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_IDEMPOTENCY_KEY_REUSED));

    when(calibration.findByKey(KEY)).thenReturn(Optional.of(new StartedRun(RUN, RUBRIC, GOLDEN, "QUEUED")));
    assertThat(confirmGoldenSet(casesRequest("MANUAL", 3), ACTOR).calibrationRunId()).isEqualTo(RUN);
    verifyNoInteractions(rubrics, goldenSets);
  }

  /** Huella que guardó la primera corrida con ese pedido. */
  private String storedHashOfTheFirstBundle() {
    stubCalibration();
    when(rubrics.createPublished(any(), any()))
        .thenReturn(new InstitutionalRubricPort.Saved(RUBRIC, "Institucional", 1));
    confirmBundle(bundleRequest("MANUAL", "Institucional", null), ACTOR);
    var hash = ArgumentCaptor.forClass(String.class);
    verify(calibration).start(eq(GOLDEN), eq(RUBRIC), eq(KEY), hash.capture(), eq(ACTOR.delegatedUserId()), isNull());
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
    assertThat(confirmBundle(reordered, ACTOR).calibrationRunId()).isEqualTo(RUN);

    var shuffled = (com.fasterxml.jackson.databind.node.ObjectNode) bundle(3).deepCopy();
    var fields = new java.util.ArrayList<String>();
    shuffled.fieldNames().forEachRemaining(fields::add);
    var inverted = BundleFixtures.MAPPER.createObjectNode();
    java.util.Collections.reverse(fields);
    fields.forEach(name -> inverted.set(name, shuffled.get(name)));
    var again = new RubricBundleConfirmationService.Confirmation(TestOrganization.ID, "MANUAL",
        new RubricBundleConfirmationService.Target("Institucional", null),
        "Evaluá la autonomía con criterio estricto.", inverted, KEY);
    assertThat(confirmBundle(again, ACTOR).calibrationRunId()).isEqualTo(RUN);
  }

  @Test
  void theSameKeyWithAnotherPromptOrOtherCasesIs409() {
    String stored = storedHashOfTheFirstBundle();
    replayOf(stored);
    var otherPrompt = new RubricBundleConfirmationService.Confirmation(TestOrganization.ID, "MANUAL",
        new RubricBundleConfirmationService.Target("Institucional", null),
        "Evaluá la claridad con criterio laxo.", bundle(3), KEY);
    assertThatThrownBy(() -> confirmBundle(otherPrompt, ACTOR))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_IDEMPOTENCY_KEY_REUSED));
    var otherCases = new RubricBundleConfirmationService.Confirmation(TestOrganization.ID, "MANUAL",
        new RubricBundleConfirmationService.Target("Institucional", null),
        "Evaluá la autonomía con criterio estricto.", bundle(4), KEY);
    assertThatThrownBy(() -> confirmBundle(otherCases, ACTOR))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_IDEMPOTENCY_KEY_REUSED));
  }

  @Test
  void aRunFromBeforeTheFingerprintIsComparedOnlyByItsKeysAndName() {
    replayOf(null);
    assertThat(confirmBundle(bundleRequest("MANUAL", "Institucional", null), ACTOR).calibrationRunId())
        .isEqualTo(RUN);
  }

  @Test
  void theSameKeyWithOtherCasesForTheSameTemplateIs409AndTheSameOnesReplay() {
    stubCalibration();
    when(calibration.profileRubric()).thenReturn(Optional.of(RUBRIC));
    when(rubrics.publishedKeys(RUBRIC)).thenReturn(Optional.of(KEYS));
    confirmGoldenSet(casesRequest("MANUAL", 3), ACTOR);
    var hash = ArgumentCaptor.forClass(String.class);
    verify(calibration).start(eq(GOLDEN), eq(RUBRIC), eq(KEY), hash.capture(), eq(ACTOR.delegatedUserId()), isNull());

    when(calibration.findByKey(KEY)).thenReturn(Optional.of(new StartedRun(RUN, RUBRIC, GOLDEN, "QUEUED")));
    when(calibration.requestHash(KEY)).thenReturn(Optional.of(hash.getValue()));
    assertThat(confirmGoldenSet(casesRequest("MANUAL", 3), ACTOR).calibrationRunId()).isEqualTo(RUN);
    assertThatThrownBy(() -> confirmGoldenSet(casesRequest("MANUAL", 4), ACTOR))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_IDEMPOTENCY_KEY_REUSED));
  }

  @Test
  void theSameKeyWithAnotherModelIs409AndWithTheSameModelReplays() {
    UUID model = UUID.randomUUID();
    stubCalibration();
    when(calibration.profileRubric()).thenReturn(Optional.of(RUBRIC));
    when(rubrics.publishedKeys(RUBRIC)).thenReturn(Optional.of(KEYS));
    service.confirmGoldenSet(casesRequest("MANUAL", 3), model, ACTOR);
    var hash = ArgumentCaptor.forClass(String.class);
    verify(calibration).start(eq(GOLDEN), eq(RUBRIC), eq(KEY), hash.capture(), eq(ACTOR.delegatedUserId()), eq(model));

    when(calibration.findByKey(KEY)).thenReturn(Optional.of(new StartedRun(RUN, RUBRIC, GOLDEN, "QUEUED")));
    when(calibration.requestHash(KEY)).thenReturn(Optional.of(hash.getValue()));
    when(keys.deploymentOf(RUN)).thenReturn(Optional.of(model));
    assertThat(service.confirmGoldenSet(casesRequest("MANUAL", 3), model, ACTOR).calibrationRunId()).isEqualTo(RUN);
    assertThat(service.confirmGoldenSet(casesRequest("MANUAL", 3), null, ACTOR).calibrationRunId()).isEqualTo(RUN);
    assertThatThrownBy(() -> service.confirmGoldenSet(casesRequest("MANUAL", 3), UUID.randomUUID(), ACTOR))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_IDEMPOTENCY_KEY_REUSED));
    assertThatThrownBy(() -> service.confirmGoldenSet(casesRequest("MANUAL", 4), null, ACTOR))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_IDEMPOTENCY_KEY_REUSED));
  }

  @Test
  void aRunWithoutModelInTheRequestRepeatedWithAnotherModelIs409AndWithoutModelReplays() {
    UUID global = UUID.randomUUID();
    stubCalibration();
    when(calibration.profileRubric()).thenReturn(Optional.of(RUBRIC));
    when(rubrics.publishedKeys(RUBRIC)).thenReturn(Optional.of(KEYS));
    confirmGoldenSet(casesRequest("MANUAL", 3), ACTOR);
    var hash = ArgumentCaptor.forClass(String.class);
    verify(calibration).start(eq(GOLDEN), eq(RUBRIC), eq(KEY), hash.capture(), eq(ACTOR.delegatedUserId()), isNull());

    when(calibration.findByKey(KEY)).thenReturn(Optional.of(new StartedRun(RUN, RUBRIC, GOLDEN, "QUEUED")));
    when(calibration.requestHash(KEY)).thenReturn(Optional.of(hash.getValue()));
    when(keys.deploymentOf(RUN)).thenReturn(Optional.of(global));
    assertThat(confirmGoldenSet(casesRequest("MANUAL", 3), ACTOR).calibrationRunId()).isEqualTo(RUN);
    assertThat(service.confirmGoldenSet(casesRequest("MANUAL", 3), global, ACTOR).calibrationRunId()).isEqualTo(RUN);
    assertThatThrownBy(() -> service.confirmGoldenSet(casesRequest("MANUAL", 3), UUID.randomUUID(), ACTOR))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_IDEMPOTENCY_KEY_REUSED));
  }

  @Test
  void theSameBundleKeyWithAnotherModelIs409() {
    UUID model = UUID.randomUUID();
    stubCalibration();
    when(calibration.profileRubric()).thenReturn(Optional.of(RUBRIC));
    when(rubrics.publishedKeys(RUBRIC)).thenReturn(Optional.of(KEYS));
    when(rubrics.createPublished(any(), eq(ACTOR.delegatedUserId())))
        .thenReturn(new InstitutionalRubricPort.Saved(RUBRIC, "Institucional", 1));
    service.confirmBundle(bundleRequest("MANUAL", "Institucional", null), model, ACTOR);
    var hash = ArgumentCaptor.forClass(String.class);
    verify(calibration).start(eq(GOLDEN), eq(RUBRIC), eq(KEY), hash.capture(), eq(ACTOR.delegatedUserId()), eq(model));

    replayOf(hash.getValue());
    when(keys.deploymentOf(RUN)).thenReturn(Optional.of(model));
    assertThat(service.confirmBundle(bundleRequest("MANUAL", "Institucional", null), model, ACTOR)
        .calibrationRunId()).isEqualTo(RUN);
    assertThat(confirmBundle(bundleRequest("MANUAL", "Institucional", null), ACTOR).calibrationRunId())
        .isEqualTo(RUN);
    assertThatThrownBy(() -> service.confirmBundle(bundleRequest("MANUAL", "Institucional", null),
        UUID.randomUUID(), ACTOR)).isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_IDEMPOTENCY_KEY_REUSED));
  }

  @Test
  void casesCanGoToTheTemplateOfTheLatestRunWhenItsFirstRunFailedAndNothingIsTheProfileYet() {
    stubCalibration();
    when(calibration.profileRubric()).thenReturn(Optional.empty());
    when(calibration.latestRunRubric()).thenReturn(Optional.of(RUBRIC));
    when(rubrics.publishedKeys(RUBRIC)).thenReturn(Optional.of(KEYS));

    assertThat(confirmGoldenSet(casesRequest("MANUAL", 3), ACTOR).calibrationRunId()).isEqualTo(RUN);
  }

  @Test
  void casesForATemplateThatIsNeitherTheProfileNorTheLatestRunAre409WithTheProfileAsHint() {
    UUID profile = UUID.randomUUID();
    when(calibration.findByKey(KEY)).thenReturn(Optional.empty());
    when(calibration.profileRubric()).thenReturn(Optional.of(profile));
    when(calibration.latestRunRubric()).thenReturn(Optional.of(UUID.randomUUID()));

    assertThatThrownBy(() -> confirmGoldenSet(casesRequest("MANUAL", 3), ACTOR))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_INSTITUTIONAL_OFFER_STALE));
    verifyNoInteractions(goldenSets);
  }
}
