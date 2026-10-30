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
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ApprovedDetailedPrompt;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidRubricBundleException;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.CourseGoldenSetVersion;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetCaseInput;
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

  private RubricBundleConfirmationService.Confirmation request(String prompt) {
    return new RubricBundleConfirmationService.Confirmation(COURSE, "AI_ASSISTED", "  Rúbrica 1 ", prompt,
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
    when(calibrations.startRun(COURSE, DRAFT, KEY, ACTOR)).thenReturn(run);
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
    order.verify(calibrations).startRun(COURSE, DRAFT, KEY, ACTOR);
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
        new RubricConfirmationLookupPort.ConfirmedRun(RUN, PACK, GOLDEN, "RUNNING", true)));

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
        new RubricConfirmationLookupPort.ConfirmedRun(RUN, PACK, GOLDEN, "RUNNING", true)), Optional.empty());

    assertThat(service.confirm(request("x"), ACTOR).calibrationRunId()).isEqualTo(RUN);
    assertThatThrownBy(() -> service.confirm(request("x"), ACTOR)).isInstanceOf(AuthoringBlockedException.class);
  }
  @Test
  void aKeyUsedByAnotherCalibrationRunIsRejected() {
    when(lookup.findByIdempotencyKey(COURSE, KEY)).thenReturn(Optional.of(
        new RubricConfirmationLookupPort.ConfirmedRun(RUN, PACK, GOLDEN, "COMPLETED", false)));

    assertThatThrownBy(() -> service.confirm(request("x"), ACTOR))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_IDEMPOTENCY_KEY_REUSED));
    verifyNoInteractions(packs, goldenSets, prompts, calibrations, guard);
  }

  @Test
  void rejectsBadFieldsBeforeCreatingAnything() {
    when(lookup.findByIdempotencyKey(COURSE, KEY)).thenReturn(Optional.empty());
    for (var bad : List.of(
        new RubricBundleConfirmationService.Confirmation(COURSE, "OTRO", "n", "p", bundle(3), KEY),
        new RubricBundleConfirmationService.Confirmation(COURSE, null, "n", "p", bundle(3), KEY),
        new RubricBundleConfirmationService.Confirmation(COURSE, "EXTERNAL_AI", " ", "p", bundle(3), KEY),
        new RubricBundleConfirmationService.Confirmation(COURSE, "EXTERNAL_AI", null, "p", bundle(3), KEY),
        new RubricBundleConfirmationService.Confirmation(COURSE, "EXTERNAL_AI", "x".repeat(161), "p", bundle(3), KEY),
        new RubricBundleConfirmationService.Confirmation(COURSE, "EXTERNAL_AI", "n", " ", bundle(3), KEY))) {
      assertThatThrownBy(() -> service.confirm(bad, ACTOR)).isInstanceOf(CodedException.class);
    }
    assertThatThrownBy(() -> service.confirm(new RubricBundleConfirmationService.Confirmation(COURSE,
        "EXTERNAL_AI", "n", "p", bundle(2), KEY), ACTOR)).isInstanceOf(InvalidRubricBundleException.class);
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
