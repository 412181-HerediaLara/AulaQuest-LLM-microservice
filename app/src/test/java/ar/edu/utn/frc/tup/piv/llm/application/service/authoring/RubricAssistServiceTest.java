package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import static ar.edu.utn.frc.tup.piv.llm.application.service.authoring.BundleFixtures.drafts;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuthoringJobStore;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJob;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.DimensionDraft;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricAuthoringInput;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricPreflightResult;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Modo A: chequeo local, un trabajo activo y propuesta solo tras una validación vigente. */
class RubricAssistServiceTest {
  private static final Instant NOW = Instant.parse("2026-10-30T12:00:00Z");
  private static final UUID COURSE = UUID.randomUUID();
  private static final CallerIdentity ACTOR = new CallerIdentity("bff", UUID.randomUUID(), null, null, true);
  private static final AuthoringJob.Owner OWNER = new AuthoringJob.Owner(COURSE, ACTOR.delegatedUserId());
  private static final String PROMPT = "Evaluá si el alumno razona antes de pedir código, si prueba ideas propias y si explica con claridad.";

  private final EvaluatorAuthoringService authoring = mock(EvaluatorAuthoringService.class);
  private final AuthoringJobStore store = mock(AuthoringJobStore.class);
  private final AuthoringLockService locks = mock(AuthoringLockService.class);
  private final RubricAuthoringProperties properties = new RubricAuthoringProperties();
  private final RubricAssistService service = new RubricAssistService(authoring, store, locks, BundleFixtures.MAPPER,
      Clock.fixed(NOW, ZoneOffset.UTC));
  private final AuthoringJob queued = new AuthoringJob(UUID.randomUUID(), OWNER, AuthoringJobKind.RUBRIC_PREFLIGHT,
      AuthoringJobStatus.QUEUED, 0, new AuthoringJob.Payload("{}", null, null));

  RubricAssistServiceTest() {
    when(locks.properties()).thenReturn(properties);
    when(authoring.submit(any(), eq(ACTOR))).thenReturn(queued);
  }

  private static RubricAuthoringInput input(String prompt) {
    return new RubricAuthoringInput(prompt, drafts(), 3);
  }

  private AuthoringJobStore.FinishedJob preflight(UUID id, boolean sufficient, String fingerprint, int minutesAgo) {
    String result = BundleFixtures.MAPPER.valueToTree(new RubricPreflightResult(sufficient, List.of(), fingerprint))
        .toString();
    return new AuthoringJobStore.FinishedJob(new AuthoringJob(id, OWNER, AuthoringJobKind.RUBRIC_PREFLIGHT,
        AuthoringJobStatus.COMPLETED, 1, new AuthoringJob.Payload(null, result, null)),
        NOW.minusSeconds(minutesAgo * 60L));
  }

  private String fingerprint(RubricAuthoringInput input) {
    return RubricAuthoringData.fingerprint(input, new AuthoringJson(BundleFixtures.MAPPER));
  }

  @Test
  void aGoodRequestEnqueuesThePreflight() {
    var job = service.requestPreflight(new RubricAssistService.Request(COURSE, input(PROMPT), null), ACTOR);

    assertThat(job).isSameAs(queued);
    var order = inOrder(store, locks, authoring);
    order.verify(store).lockOwner(OWNER);
    order.verify(locks).requireUnblocked(OWNER);
    order.verify(store).hasActive(OWNER, AuthoringJobKind.RUBRIC_PREFLIGHT);
    order.verify(authoring).submit(new EvaluatorAuthoringService.Submission(COURSE, AuthoringJobKind.RUBRIC_PREFLIGHT,
        input(PROMPT), null), ACTOR);
  }

  @Test
  void shortTextFailsLocallyWithoutSpendingTokens() {
    assertThatThrownBy(() -> service.requestPreflight(new RubricAssistService.Request(COURSE, input("corto"), null),
        ACTOR)).isInstanceOf(CodedException.class);
    var thin = new RubricAuthoringInput(PROMPT, List.of(
        new DimensionDraft("a", "A", BigDecimal.valueOf(100), "poco")), 3);
    assertThatThrownBy(() -> service.requestPreflight(new RubricAssistService.Request(COURSE, thin, null), ACTOR))
        .isInstanceOf(CodedException.class);
    verify(authoring, never()).submit(any(), any());
  }

  @Test
  void oneActiveJobAtATimeAndABlockedTeacherWaits() {
    when(store.hasActive(OWNER, AuthoringJobKind.RUBRIC_PREFLIGHT)).thenReturn(true);
    assertThatThrownBy(() -> service.requestPreflight(new RubricAssistService.Request(COURSE, input(PROMPT), null),
        ACTOR)).isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo("AUTHORING_JOB_ACTIVE"));

    doThrow(new AuthoringBlockedException(NOW, 10)).when(locks).requireUnblocked(OWNER);
    assertThatThrownBy(() -> service.requestProposal(new RubricAssistService.Request(COURSE, input(PROMPT), null),
        UUID.randomUUID(), ACTOR)).isInstanceOf(AuthoringBlockedException.class);
    verify(authoring, never()).submit(any(), any());
  }

  @Test
  void theProposalNeedsTheLatestSufficientPreflightOfTheSameRequest() {
    UUID id = UUID.randomUUID();
    var request = new RubricAssistService.Request(COURSE, input(PROMPT), null);
    when(store.recentCompleted(OWNER, AuthoringJobKind.RUBRIC_PREFLIGHT, 1))
        .thenReturn(List.of(preflight(id, true, fingerprint(input(PROMPT)), 5)));

    assertThat(service.requestProposal(request, id, ACTOR)).isSameAs(queued);
    var order = inOrder(store, authoring);
    order.verify(store).lockOwner(OWNER);
    order.verify(authoring).submit(new EvaluatorAuthoringService.Submission(COURSE,
        AuthoringJobKind.RUBRIC_BUNDLE_PROPOSAL, input(PROMPT), null), ACTOR);
  }

  @Test
  void activeRequestsWithTheSameKeyReplayForBothKinds() {
    UUID key = UUID.randomUUID();
    UUID preflightId = UUID.randomUUID();
    var request = new RubricAssistService.Request(COURSE, input(PROMPT), key);
    when(store.existsByKey(OWNER, AuthoringJobKind.RUBRIC_PREFLIGHT, key)).thenReturn(true);
    when(store.existsByKey(OWNER, AuthoringJobKind.RUBRIC_BUNDLE_PROPOSAL, key)).thenReturn(true);
    when(store.recentCompleted(OWNER, AuthoringJobKind.RUBRIC_PREFLIGHT, 1))
        .thenReturn(List.of(preflight(preflightId, true, fingerprint(input(PROMPT)), 1)));

    assertThat(service.requestPreflight(request, ACTOR)).isSameAs(queued);
    assertThat(service.requestProposal(request, preflightId, ACTOR)).isSameAs(queued);
    verify(store, never()).hasActive(any(), any());
  }
  @Test
  void anotherStaleInsufficientOrChangedPreflightIsRejected() {
    UUID id = UUID.randomUUID();
    var request = new RubricAssistService.Request(COURSE, input(PROMPT), null);
    String good = fingerprint(input(PROMPT));
    for (var latest : List.of(preflight(UUID.randomUUID(), true, good, 1), preflight(id, true, good, 31),
        preflight(id, false, good, 1), preflight(id, true, "otro", 1))) {
      when(store.recentCompleted(OWNER, AuthoringJobKind.RUBRIC_PREFLIGHT, 1)).thenReturn(List.of(latest));
      assertThatThrownBy(() -> service.requestProposal(request, id, ACTOR))
          .isInstanceOfSatisfying(CodedException.class,
              e -> assertThat(e.code()).isEqualTo("AUTHORING_PREFLIGHT_REQUIRED"));
    }
    when(store.recentCompleted(OWNER, AuthoringJobKind.RUBRIC_PREFLIGHT, 1)).thenReturn(List.of());
    assertThatThrownBy(() -> service.requestProposal(request, id, ACTOR)).isInstanceOf(CodedException.class);
    verify(authoring, never()).submit(any(), any());
  }

  @Test
  void aTeacherOnlySeesTheirOwnJobsAndTheirLock() {
    UUID id = queued.id();
    when(authoring.find(COURSE, AuthoringJobKind.RUBRIC_PREFLIGHT, id)).thenReturn(Optional.of(queued));
    assertThat(service.find(COURSE, AuthoringJobKind.RUBRIC_PREFLIGHT, id, ACTOR)).contains(queued);
    var other = new CallerIdentity("bff", UUID.randomUUID(), null, null, true);
    assertThat(service.find(COURSE, AuthoringJobKind.RUBRIC_PREFLIGHT, id, other)).isEmpty();
    var service2 = new AuthoringJob(id, new AuthoringJob.Owner(COURSE, null), AuthoringJobKind.RUBRIC_PREFLIGHT,
        AuthoringJobStatus.QUEUED, 0, new AuthoringJob.Payload(null, null, null));
    when(authoring.find(COURSE, AuthoringJobKind.RUBRIC_PREFLIGHT, id)).thenReturn(Optional.of(service2));
    assertThat(service.find(COURSE, AuthoringJobKind.RUBRIC_PREFLIGHT, id, ACTOR)).isEmpty();

    var status = new AuthoringLockService.LockStatus(false, null, 1);
    when(locks.status(OWNER)).thenReturn(status);
    assertThat(service.lock(COURSE, ACTOR)).isEqualTo(status);
    assertThat(service.defaultCaseCount()).isEqualTo(3);
  }

  @Test
  void aProposalWithAnotherModelThanThePreflightNeedsANewPreflight() {
    UUID chosen = UUID.randomUUID();
    var withModel = new RubricAuthoringInput(PROMPT, drafts(), 3, chosen);
    var otherModel = new RubricAuthoringInput(PROMPT, drafts(), 3, UUID.randomUUID());
    UUID id = UUID.randomUUID();
    when(store.recentCompleted(OWNER, AuthoringJobKind.RUBRIC_PREFLIGHT, 1))
        .thenReturn(List.of(preflight(id, true, fingerprint(withModel), 5)));

    assertThat(service.requestProposal(new RubricAssistService.Request(COURSE, withModel, null), id, ACTOR))
        .isSameAs(queued);
    assertThatThrownBy(() -> service.requestProposal(new RubricAssistService.Request(COURSE, otherModel, null), id,
        ACTOR)).isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo("AUTHORING_PREFLIGHT_REQUIRED"));
    assertThatThrownBy(() -> service.requestProposal(new RubricAssistService.Request(COURSE, input(PROMPT), null), id,
        ACTOR)).isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo("AUTHORING_PREFLIGHT_REQUIRED"));
  }

  @Test
  void theModelIsPartOfTheFingerprintButARequestWithoutOneKeepsTheOldOne() {
    var plain = input(PROMPT);
    var chosen = new RubricAuthoringInput(PROMPT, drafts(), 3, UUID.randomUUID());

    assertThat(fingerprint(chosen)).isNotEqualTo(fingerprint(plain));
    assertThat(fingerprint(new RubricAuthoringInput(PROMPT, drafts(), 5))).isEqualTo(fingerprint(plain));
  }
}
