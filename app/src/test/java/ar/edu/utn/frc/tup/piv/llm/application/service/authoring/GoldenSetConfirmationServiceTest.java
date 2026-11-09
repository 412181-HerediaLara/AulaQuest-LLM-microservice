package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import static ar.edu.utn.frc.tup.piv.llm.application.service.authoring.BundleFixtures.bundle;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.calibration.CalibrationDraftService;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationDraftRun;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftPort.ResourceSelection;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RubricConfirmationLookupPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseGoldenSetService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseRubricPackService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.DimensionCustomInput;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidRubricBundleException;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.CourseGoldenSetVersion;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetCaseInput;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Casos de prueba nuevos para un pack publicado: todo o nada, a mano o con IA. */
class GoldenSetConfirmationServiceTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID PACK = UUID.randomUUID();
  private static final UUID KEY = UUID.randomUUID();
  private static final UUID GOLDEN = UUID.randomUUID();
  private static final UUID DRAFT = UUID.randomUUID();
  private static final UUID RUN = UUID.randomUUID();
  private static final CallerIdentity ACTOR = new CallerIdentity("bff", UUID.randomUUID(), "req", null, true);

  private final CourseRubricPackService packs = mock(CourseRubricPackService.class);
  private final CourseGoldenSetService goldenSets = mock(CourseGoldenSetService.class);
  private final CalibrationDraftService calibrations = mock(CalibrationDraftService.class);
  private final RubricConfirmationLookupPort lookup = mock(RubricConfirmationLookupPort.class);
  private final CourseAiGuard guard = mock(CourseAiGuard.class);
  private final GoldenSetConfirmationService service =
      new GoldenSetConfirmationService(packs, goldenSets, calibrations, lookup, guard);

  private static JsonNode cases(int count) {
    return bundle(count).get("golden_cases");
  }

  private static GoldenSetConfirmationService.Confirmation request(String origin, String name, JsonNode cases) {
    return new GoldenSetConfirmationService.Confirmation(COURSE, PACK, origin, name, cases, KEY);
  }

  private static CourseRubricPackService.PackVersion pack(String state, String... keys) {
    var dims = java.util.Arrays.stream(keys)
        .map(k -> new DimensionCustomInput(k, k, "c", null, BigDecimal.valueOf(50))).toList();
    return new CourseRubricPackService.PackVersion(PACK, UUID.randomUUID(), 1, "R", state, 1, dims);
  }

  private void stubHappyPath() {
    when(lookup.findByIdempotencyKey(COURSE, KEY)).thenReturn(Optional.empty());
    when(packs.get(COURSE, PACK)).thenReturn(pack("PUBLISHED", "autonomia", "claridad"));
    when(goldenSets.createPreparedDraft(eq(COURSE), eq("Casos nuevos"), any(), eq(ACTOR)))
        .thenReturn(new CourseGoldenSetVersion(GOLDEN, UUID.randomUUID(), 1, "DRAFT", null));
    var draft = mock(CalibrationDraft.class);
    when(draft.draftId()).thenReturn(DRAFT);
    when(calibrations.create(eq(COURSE), eq(null), anyString(), any(), eq(ACTOR))).thenReturn(draft);
    var run = mock(CalibrationDraftRun.class);
    when(run.id()).thenReturn(RUN);
    when(run.state()).thenReturn("QUEUED");
    when(calibrations.startRun(COURSE, DRAFT, KEY, ACTOR, null)).thenReturn(run);
  }

  @Test
  void createsAGoldenSetPreparedForThePackPublishesItAndQueuesTheCalibration() {
    stubHappyPath();

    var done = service.confirm(request("MANUAL", " Casos nuevos ", cases(3)), ACTOR);

    assertThat(done).isEqualTo(new GoldenSetConfirmationService.Confirmed(GOLDEN, RUN, "QUEUED"));
    var order = inOrder(guard, goldenSets, calibrations);
    order.verify(guard).requireCalibration(COURSE, AiCallDomain.PLATFORM);
    order.verify(goldenSets).createPreparedDraft(eq(COURSE), eq("Casos nuevos"),
        eq(new CourseGoldenSetService.PreparedFor(PACK, List.of("autonomia", "claridad"))), eq(ACTOR));
    order.verify(goldenSets, times(3)).addCase(eq(COURSE), eq(GOLDEN), any(GoldenSetCaseInput.class), eq(ACTOR));
    order.verify(goldenSets).publish(COURSE, GOLDEN, ACTOR);
    order.verify(calibrations).create(eq(COURSE), eq(null), eq(GoldenSetConfirmationService.BASELINE),
        eq(new ResourceSelection(PACK, GOLDEN, null, List.of())), eq(ACTOR));
    order.verify(calibrations).startRun(COURSE, DRAFT, KEY, ACTOR, null);
    var added = ArgumentCaptor.forClass(GoldenSetCaseInput.class);
    verify(goldenSets, times(3)).addCase(eq(COURSE), eq(GOLDEN), added.capture(), eq(ACTOR));
    assertThat(added.getValue().metadata().get("origin").asText()).isEqualTo("MANUAL");
    assertThat(added.getValue().referenceScores().get("autonomia").asInt()).isEqualTo(30);
  }

  @Test
  void acceptsEmptyOrOmittedJustificationsAndUsesDefaultFallback() {
    stubHappyPath();
    var node = cases(3);
    for (int i = 0; i < node.size(); i++) {
      var justifications = (ObjectNode) node.get(i).get("score_justifications");
      if (i == 0) {
        ((ObjectNode) node.get(i)).remove("score_justifications");
      } else if (i == 1) {
        ((ObjectNode) node.get(i)).putNull("score_justifications");
      } else {
        justifications.remove("autonomia");
        justifications.putNull("claridad");
      }
    }

    var done = service.confirm(request("MANUAL", " Casos nuevos ", node), ACTOR);

    assertThat(done).isEqualTo(new GoldenSetConfirmationService.Confirmed(GOLDEN, RUN, "QUEUED"));
    var added = ArgumentCaptor.forClass(GoldenSetCaseInput.class);
    verify(goldenSets, times(3)).addCase(eq(COURSE), eq(GOLDEN), added.capture(), eq(ACTOR));
    for (var caseInput : added.getAllValues()) {
      assertThat(caseInput.scoreJustifications().get("autonomia").asText())
          .isEqualTo(BundleCasesReader.DEFAULT_JUSTIFICATION);
      assertThat(caseInput.scoreJustifications().get("claridad").asText())
          .isEqualTo(BundleCasesReader.DEFAULT_JUSTIFICATION);
    }
  }

  @Test
  void theSameKeyForTheSamePackReturnsWhatWasCreatedAndABundleOrAnotherPackIsRejected() {
    when(lookup.findByIdempotencyKey(COURSE, KEY)).thenReturn(
        Optional.of(new RubricConfirmationLookupPort.ConfirmedRun(RUN, PACK, GOLDEN, "RUNNING", true, true)),
        Optional.of(new RubricConfirmationLookupPort.ConfirmedRun(RUN, UUID.randomUUID(), GOLDEN, "RUNNING", true, true)),
        Optional.of(new RubricConfirmationLookupPort.ConfirmedRun(RUN, PACK, GOLDEN, "RUNNING", true, false)),
        Optional.of(new RubricConfirmationLookupPort.ConfirmedRun(RUN, PACK, GOLDEN, "RUNNING", false, false)));

    assertThat(service.confirm(request("MANUAL", "Casos nuevos", cases(3)), ACTOR))
        .isEqualTo(new GoldenSetConfirmationService.Confirmed(GOLDEN, RUN, "RUNNING"));
    for (int i = 0; i < 3; i++) {
      assertThatThrownBy(() -> service.confirm(request("MANUAL", "Casos nuevos", cases(3)), ACTOR))
          .isInstanceOfSatisfying(CodedException.class,
              e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_IDEMPOTENCY_KEY_REUSED));
    }
    verifyNoInteractions(packs, goldenSets, calibrations, guard);
  }

  @Test
  void theSameKeyWithAnotherModelIsRejectedAndWithTheSameModelReplays() {
    UUID model = UUID.randomUUID();
    when(lookup.findByIdempotencyKey(COURSE, KEY)).thenReturn(
        Optional.of(new RubricConfirmationLookupPort.ConfirmedRun(RUN, PACK, GOLDEN, "RUNNING", true, true)));
    when(lookup.deploymentOf(RUN)).thenReturn(Optional.of(model));

    assertThat(service.confirm(request("MANUAL", "Casos nuevos", cases(3)), model, ACTOR))
        .isEqualTo(new GoldenSetConfirmationService.Confirmed(GOLDEN, RUN, "RUNNING"));
    assertThatThrownBy(() -> service.confirm(request("MANUAL", "Casos nuevos", cases(3)), UUID.randomUUID(), ACTOR))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_IDEMPOTENCY_KEY_REUSED));
    verifyNoInteractions(packs, goldenSets, calibrations, guard);
  }

  @Test
  void theAiOriginsAreAcceptedAndRecordedOnEveryCase() {
    for (String origin : List.of("AI_ASSISTED", "EXTERNAL_AI")) {
      stubHappyPath();

      var done = service.confirm(request(origin, "Casos nuevos", cases(3)), ACTOR);

      assertThat(done).isEqualTo(new GoldenSetConfirmationService.Confirmed(GOLDEN, RUN, "QUEUED"));
      var added = ArgumentCaptor.forClass(GoldenSetCaseInput.class);
      verify(goldenSets, times(3)).addCase(eq(COURSE), eq(GOLDEN), added.capture(), eq(ACTOR));
      assertThat(added.getAllValues()).allSatisfy(
          c -> assertThat(c.metadata().get("origin").asText()).isEqualTo(origin));
      org.mockito.Mockito.clearInvocations(goldenSets);
    }
    verify(guard, times(2)).requireCalibration(COURSE, AiCallDomain.PLATFORM);
  }

  @Test
  void theInstitutionalTemplateOfTheAdminAcceptsTheSameThreeOriginsAndRejectsOthers() {
    assertThatThrownBy(() -> GoldenSetConfirmationService.checked(request("OTHER", "Casos", cases(3))))
        .isInstanceOfSatisfying(CodedException.class, e -> assertThat(e.errors()).hasSize(1));
    for (String origin : List.of("MANUAL", "AI_ASSISTED", "EXTERNAL_AI")) {
      assertThat(GoldenSetConfirmationService.checked(request(origin, " Casos ", cases(3)))).isEqualTo("Casos");
    }
  }

  @Test
  void thePickedModelIsCheckedFirstAndCalibratesTheRun() {
    stubHappyPath();
    UUID model = UUID.randomUUID();
    var queued = calibrations.startRun(COURSE, DRAFT, KEY, ACTOR, null);
    when(calibrations.startRun(COURSE, DRAFT, KEY, ACTOR, model)).thenReturn(queued);

    var done = service.confirm(request("MANUAL", "Casos nuevos", cases(3)), model, ACTOR);

    assertThat(done.calibrationRunId()).isEqualTo(RUN);
    var order = inOrder(calibrations, goldenSets);
    order.verify(calibrations).requireCandidate(COURSE, model);
    order.verify(goldenSets).createPreparedDraft(eq(COURSE), eq("Casos nuevos"), any(), eq(ACTOR));
    order.verify(calibrations).startRun(COURSE, DRAFT, KEY, ACTOR, model);
  }

  @Test
  void aPickedModelThatIsNotACandidateCreatesNothing() {
    when(lookup.findByIdempotencyKey(COURSE, KEY)).thenReturn(Optional.empty());
    UUID model = UUID.randomUUID();
    when(calibrations.requireCandidate(COURSE, model)).thenThrow(
        CatalogCodes.unprocessable("no", "deployment_id", CatalogCodes.VALIDATION_INVALID_VALUE, java.util.Map.of()));

    assertThatThrownBy(() -> service.confirm(request("MANUAL", "Casos nuevos", cases(3)), model, ACTOR))
        .isInstanceOfSatisfying(CodedException.class, e -> assertThat(e.errors()).hasSize(1));

    verifyNoInteractions(packs, goldenSets, guard);
    verify(calibrations, org.mockito.Mockito.never()).create(any(), any(), anyString(), any(), any());
  }

  @Test
  void withoutAPickedModelTheRunIsStartedWithNone() {
    stubHappyPath();

    service.confirm(request("MANUAL", "Casos nuevos", cases(3)), ACTOR);

    verify(calibrations, org.mockito.Mockito.never()).requireCandidate(any(), any());
    verify(calibrations).startRun(COURSE, DRAFT, KEY, ACTOR, null);
  }

  @Test
  void onlyKnownOriginsAndWithAName() {
    when(lookup.findByIdempotencyKey(COURSE, KEY)).thenReturn(Optional.empty());
    for (var bad : List.of(request("OTHER", "n", cases(3)), request(null, "n", cases(3)),
        request("MANUAL", " ", cases(3)), request("MANUAL", null, cases(3)),
        request("MANUAL", "x".repeat(161), cases(3)))) {
      assertThatThrownBy(() -> service.confirm(bad, ACTOR)).isInstanceOfSatisfying(CodedException.class,
          e -> assertThat(e.errors()).hasSize(1));
    }
    verifyNoInteractions(packs, goldenSets, calibrations, guard);
  }

  @Test
  void aPackThatIsMissingOrNotPublishedStopsEverything() {
    when(lookup.findByIdempotencyKey(COURSE, KEY)).thenReturn(Optional.empty());
    when(packs.get(COURSE, PACK)).thenThrow(new ResourceNotFoundException("no"))
        .thenReturn(pack("DRAFT", "autonomia", "claridad"));

    assertThatThrownBy(() -> service.confirm(request("MANUAL", "n", cases(3)), ACTOR))
        .isInstanceOf(ResourceNotFoundException.class);
    assertThatThrownBy(() -> service.confirm(request("MANUAL", "n", cases(3)), ACTOR))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_VERSION_SOURCE_NOT_PUBLISHED));
    verifyNoInteractions(goldenSets, calibrations, guard);
  }

  @Test
  void casesAreCheckedAgainstThePackKeysWithAnErrorPerPath() {
    when(lookup.findByIdempotencyKey(COURSE, KEY)).thenReturn(Optional.empty());
    when(packs.get(COURSE, PACK)).thenReturn(pack("PUBLISHED", "autonomia", "precision"));

    assertThatThrownBy(() -> service.confirm(request("MANUAL", "n", cases(3)), ACTOR))
        .isInstanceOfSatisfying(InvalidRubricBundleException.class,
            e -> assertThat(e.violations()).isNotEmpty()
                .allSatisfy(v -> assertThat(v.path()).startsWith("golden_cases[")));
    when(packs.get(COURSE, PACK)).thenReturn(pack("PUBLISHED", "autonomia", "claridad"));
    assertThatThrownBy(() -> service.confirm(request("MANUAL", "n", cases(2)), ACTOR))
        .isInstanceOf(InvalidRubricBundleException.class);
    assertThatThrownBy(() -> service.confirm(request("MANUAL", "n", null), ACTOR))
        .isInstanceOf(InvalidRubricBundleException.class);
    verifyNoInteractions(goldenSets, calibrations, guard);
  }
}
