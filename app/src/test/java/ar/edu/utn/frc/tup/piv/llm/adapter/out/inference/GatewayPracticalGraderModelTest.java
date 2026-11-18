package ar.edu.utn.frc.tup.piv.llm.adapter.out.inference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ModelDeploymentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.inference.InferenceOutcomeUnknownException;
import ar.edu.utn.frc.tup.piv.llm.application.inference.InferenceProviderRejectedException;
import ar.edu.utn.frc.tup.piv.llm.application.inference.InferenceProviderUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort.ModelCandidate;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyRouting;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.ProviderSessionScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ProviderUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceKey;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation.WaitReason;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.ModelRun;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** El modelo PRACTICAL_GRADER: disponibilidad, estimación, salida cortada y
 * qué se considera incierto o rechazado. */
class GatewayPracticalGraderModelTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID DEPLOYMENT = UUID.randomUUID();
  private static final InferenceKey KEY = new InferenceKey("practical-challenge-service", COURSE, UUID.randomUUID());
  private static final InferenceOperation.Payload PAYLOAD =
      new InferenceOperation.Payload("system", "user", "{}", BigDecimal.ZERO);

  private final FunctionModelConfigRepository configs = mock(FunctionModelConfigRepository.class);
  private final ModelDeploymentRepository deployments = mock(ModelDeploymentRepository.class);
  private final GatewayExecutor executor = mock(GatewayExecutor.class);
  private final GatewayUsageLog usage = mock(GatewayUsageLog.class);
  private final GatewayPracticalGraderModel model = new GatewayPracticalGraderModel(configs, deployments,
      mock(ModelInvocationPort.class), executor, usage, new PracticalInferenceLimits(10, Duration.ofSeconds(5)));

  private void assigned() {
    when(configs.find(ModelFunction.PRACTICAL_GRADER, COURSE))
        .thenReturn(Optional.of(new FunctionModelConfigRepository.Config(DEPLOYMENT, true)));
    when(deployments.byId(DEPLOYMENT))
        .thenReturn(Optional.of(new ModelDeploymentSummary(DEPLOYMENT, "FAKE", "m", "v1", "ENABLED")));
    when(usage.costOf(eq("fake"), eq("m"), anyInt(), anyInt())).thenReturn(new BigDecimal("0.01"));
  }

  @Test
  void anActivatedTeacherKeyServesFirstAtNoCostForThePlatformAndAFailureFallsBackToTheCourseModel() {
    assigned();
    UUID credential = UUID.randomUUID();
    var routing = mock(PersonalKeyRouting.class);
    when(routing.resolve(eq(PersonalKeyUse.PRACTICAL_GRADER), any())).thenReturn(Optional.of(new ModelCandidate(0,
        new ModelDeploymentSummary(UUID.randomUUID(), "FAKE", "teacher-m", "v2", "ENABLED"), credential)));
    model.setPersonalKeys(routing);
    var targets = new ArrayList<GatewayExecutor.Target>();
    when(executor.run(any())).thenAnswer(call -> {
      GatewayExecutor.Spec<?> spec = call.getArgument(0);
      targets.add(spec.target());
      if (targets.size() == 2) {
        throw new ProviderException("X", "la key falló", null, ProviderFailure.http(401));
      }
      return new ModelInvocationResult("{}", "fake", spec.target().model(), 3, 2);
    });

    var served = model.invoke(KEY, PAYLOAD);

    assertThat(targets).singleElement().satisfies(target -> {
      assertThat(target.credentialId()).isEqualTo(credential);
      assertThat(target.model()).isEqualTo("teacher-m");
    });
    assertThat(served.costUsd()).isEqualByComparingTo("0");
    assertThat(served.run().model().configurationVersion()).isEqualTo("v2");

    targets.clear();
    targets.add(null);
    var fallback = model.invoke(KEY, PAYLOAD);

    assertThat(targets).hasSize(3);
    assertThat(targets.get(2).credentialId()).isNull();
    assertThat(targets.get(2).model()).isEqualTo("m");
    assertThat(fallback.costUsd()).isEqualByComparingTo("0.01");
  }

  @Test
  void aTeacherKeyFailureFallsBackToTheOrganizationAndSaysSo() {
    assigned();
    var routing = mock(PersonalKeyRouting.class);
    when(routing.resolve(eq(PersonalKeyUse.PRACTICAL_GRADER), any())).thenReturn(Optional.of(new ModelCandidate(0,
        new ModelDeploymentSummary(UUID.randomUUID(), "FAKE", "teacher-m", "v2", "ENABLED"), UUID.randomUUID())));
    model.setPersonalKeys(routing);
    var calls = new AtomicInteger();
    when(executor.run(any())).thenAnswer(call -> {
      GatewayExecutor.Spec<?> spec = call.getArgument(0);
      if (calls.incrementAndGet() == 1) {
        throw new ProviderException("X", "la key falló", null, ProviderFailure.http(401));
      }
      return new ModelInvocationResult("{}", "fake", spec.target().model(), 3, 2);
    });

    var reply = model.invoke(KEY, PAYLOAD);

    assertThat(reply.run().credential()).isEqualTo(
        ModelRun.Credential.organization(ModelRun.FallbackReason.TEACHER_KEY_REJECTED));
  }

  @Test
  void aTeacherKeyThatServesSaysPersonal() {
    assigned();
    var routing = mock(PersonalKeyRouting.class);
    when(routing.resolve(eq(PersonalKeyUse.PRACTICAL_GRADER), any())).thenReturn(Optional.of(new ModelCandidate(0,
        new ModelDeploymentSummary(UUID.randomUUID(), "FAKE", "teacher-m", "v2", "ENABLED"), UUID.randomUUID())));
    model.setPersonalKeys(routing);
    when(executor.run(any())).thenAnswer(call -> {
      GatewayExecutor.Spec<?> spec = call.getArgument(0);
      return new ModelInvocationResult("{}", "fake", spec.target().model(), 3, 2);
    });

    var reply = model.invoke(KEY, PAYLOAD);

    assertThat(reply.run().credential()).isEqualTo(ModelRun.Credential.personal());
  }

  @Test
  void withoutATeacherKeyTheOrganizationGradesAndSaysThereWasNone() {
    assigned();
    when(executor.run(any())).thenAnswer(call -> {
      GatewayExecutor.Spec<?> spec = call.getArgument(0);
      return new ModelInvocationResult("{}", "fake", spec.target().model(), 3, 2);
    });

    var reply = model.invoke(KEY, PAYLOAD);

    assertThat(reply.run().credential()).isEqualTo(
        ModelRun.Credential.organization(ModelRun.FallbackReason.NO_TEACHER_KEY));
  }

  @Test
  void theTeacherKeyRouteSendsTheSessionHeader() {
    assigned();
    var routing = mock(PersonalKeyRouting.class);
    when(routing.resolve(eq(PersonalKeyUse.PRACTICAL_GRADER), any())).thenReturn(Optional.of(new ModelCandidate(0,
        new ModelDeploymentSummary(UUID.randomUUID(), "FAKE", "teacher-m", "v2", "ENABLED"), UUID.randomUUID())));
    model.setPersonalKeys(routing);
    var sessions = new ArrayList<String>();
    when(executor.run(any())).thenAnswer(call -> {
      GatewayExecutor.Spec<?> spec = call.getArgument(0);
      sessions.add(ProviderSessionScope.current());
      if (sessions.size() == 1) {
        throw new ProviderException("X", "la key falló", null, ProviderFailure.http(401));
      }
      return new ModelInvocationResult("{}", "fake", spec.target().model(), 3, 2);
    });

    model.invoke(KEY, PAYLOAD);

    assertThat(sessions).hasSize(2).doesNotContainNull();
    assertThat(sessions.get(1)).as("one stable id per inference, also for the fallback").isEqualTo(sessions.get(0));
    assertThat(sessions.get(0)).isNotEqualTo(KEY.inferenceId().toString());
    assertThat(ProviderSessionScope.current()).isNull();
  }

  @Test
  void aTeacherKeyTimeoutIsAnUnknownOutcomeAndNeverRetriesWithThePlatformKey() {
    assigned();
    var routing = mock(PersonalKeyRouting.class);
    when(routing.resolve(eq(PersonalKeyUse.PRACTICAL_GRADER), any())).thenReturn(Optional.of(new ModelCandidate(0,
        new ModelDeploymentSummary(UUID.randomUUID(), "FAKE", "teacher-m", "v2", "ENABLED"), UUID.randomUUID())));
    model.setPersonalKeys(routing);
    var invocations = new AtomicInteger();
    when(executor.run(any())).thenAnswer(call -> {
      invocations.incrementAndGet();
      throw new ModelTimeoutException("timeout");
    });

    assertThatThrownBy(() -> model.invoke(KEY, PAYLOAD)).isInstanceOf(InferenceOutcomeUnknownException.class);
    assertThat(invocations).hasValue(1);
  }

  @Test
  void aTeacherConnectionLostAfterAcceptanceNeverFallsBackToThePlatformKey() {
    assigned();
    var routing = mock(PersonalKeyRouting.class);
    when(routing.resolve(eq(PersonalKeyUse.PRACTICAL_GRADER), any())).thenReturn(Optional.of(new ModelCandidate(0,
        new ModelDeploymentSummary(UUID.randomUUID(), "FAKE", "teacher-m", "v2", "ENABLED"), UUID.randomUUID())));
    model.setPersonalKeys(routing);
    var invocations = new AtomicInteger();
    when(executor.run(any())).thenAnswer(call -> {
      invocations.incrementAndGet();
      throw new ProviderException("X", "secret response", new java.net.SocketException("reset after acceptance"),
          ProviderFailure.of(ProviderFailureCategory.TRANSPORT_FAILURE));
    });

    assertThatThrownBy(() -> model.invoke(KEY, PAYLOAD)).isInstanceOf(InferenceOutcomeUnknownException.class)
        .hasMessage("TRANSPORT_FAILURE");
    assertThat(invocations).hasValue(1);
  }

  @Test
  void aFailingTeacherKeyWithoutACourseModelIsARejection() {
    var routing = mock(PersonalKeyRouting.class);
    when(routing.resolve(eq(PersonalKeyUse.PRACTICAL_GRADER), any())).thenReturn(Optional.of(new ModelCandidate(0,
        new ModelDeploymentSummary(UUID.randomUUID(), "FAKE", "teacher-m", "v2", "ENABLED"), UUID.randomUUID())));
    model.setPersonalKeys(routing);
    doThrow(new ProviderException("X", "la key falló", null, ProviderFailure.http(401)))
        .when(executor).run(any());

    assertThatThrownBy(() -> model.invoke(KEY, PAYLOAD)).isInstanceOf(InferenceProviderRejectedException.class);
  }

  @Test
  void withoutAnEnabledAssignmentThereIsNoModel() {
    when(configs.find(ModelFunction.PRACTICAL_GRADER, COURSE))
        .thenReturn(Optional.of(new FunctionModelConfigRepository.Config(DEPLOYMENT, false)));

    assertThat(model.available(COURSE)).isFalse();
    assertThat(model.estimateUsd(COURSE, PAYLOAD.messages(), null)).isEqualByComparingTo("0");
    assertThatThrownBy(() -> model.invoke(KEY, PAYLOAD)).isInstanceOf(InferenceProviderRejectedException.class);
    assertThat(model.lookup(KEY)).isEmpty();
  }

  @Test
  void aReplyAtTheTokenCapIsTruncatedAndOneBelowItStops() {
    assigned();
    assertThat(model.available(COURSE)).isTrue();
    assertThat(model.estimateUsd(COURSE, PAYLOAD.messages(), 4)).isEqualByComparingTo("0.01");
    when(executor.run(any())).thenReturn(new ModelInvocationResult("{\"a\":", "fake", "m", 3, 10));

    var cut = model.invoke(KEY, PAYLOAD);

    assertThat(cut.truncated()).isTrue();
    assertThat(cut.run().finish()).isEqualTo(ModelRun.FinishReason.LENGTH);
    assertThat(cut.providerReported()).isTrue();
    assertThat(cut.costUsd()).isEqualByComparingTo("0.01");
    assertThat(cut.run().model().configurationVersion()).isEqualTo("v1");

    when(executor.run(any())).thenReturn(new ModelInvocationResult("{}", "fake", "m", 3, 2));
    var done = model.invoke(KEY, PAYLOAD);
    assertThat(done.truncated()).isFalse();
    assertThat(done.run().finish()).isEqualTo(ModelRun.FinishReason.STOP);

    when(executor.run(any())).thenReturn(new ModelInvocationResult("{}", "fake", "m"));
    var unknownUsage = model.invoke(KEY, PAYLOAD);
    assertThat(unknownUsage.run().finish()).isNull();
    assertThat(unknownUsage.providerReported()).isFalse();
  }

  @Test
  void theFinishReasonReportedByTheProviderWinsOverTheTokenCapHeuristic() {
    assigned();
    when(executor.run(any())).thenReturn(new ModelInvocationResult("{}", "fake", "m", 3, 10)
        .withCompletion(new ModelInvocationResult.Completion(ModelRun.FinishReason.STOP, null)));

    var atCapButDone = model.invoke(KEY, PAYLOAD);

    assertThat(atCapButDone.truncated()).isFalse();
    assertThat(atCapButDone.run().finish()).isEqualTo(ModelRun.FinishReason.STOP);

    when(executor.run(any())).thenReturn(new ModelInvocationResult("{\"a\":", "fake", "m", 3, 4)
        .withCompletion(new ModelInvocationResult.Completion(ModelRun.FinishReason.LENGTH, null)));
    var belowCapButCut = model.invoke(KEY, PAYLOAD);

    assertThat(belowCapButCut.truncated()).isTrue();
    assertThat(belowCapButCut.run().finish()).isEqualTo(ModelRun.FinishReason.LENGTH);
  }

  @Test
  void theReasoningTheProviderBillsAsOutputIsCharged() {
    assigned();
    when(usage.costOf("fake", "m", 3, 9)).thenReturn(new BigDecimal("0.05"));
    when(executor.run(any())).thenReturn(new ModelInvocationResult("{}", "fake", "m", 3, 9)
        .withCompletion(new ModelInvocationResult.Completion(ModelRun.FinishReason.STOP, 7)));

    var reply = model.invoke(KEY, PAYLOAD);

    assertThat(reply.run().usage().outputTokens()).isEqualTo(9);
    assertThat(reply.costUsd()).isEqualByComparingTo("0.05");
    assertThat(reply.truncated()).isFalse();
  }

  @Test
  void aTimeoutAndAFailureWithoutHttpEvidenceAreUncertain() {
    assigned();
    doThrow(new ModelTimeoutException("t")).when(executor).run(any());
    assertThatThrownBy(() -> model.invoke(KEY, PAYLOAD)).isInstanceOf(InferenceOutcomeUnknownException.class);

    doThrow(new IllegalStateException("provider said no")).when(executor).run(any());
    assertThatThrownBy(() -> model.invoke(KEY, PAYLOAD)).isInstanceOf(InferenceOutcomeUnknownException.class);
  }

  @Test
  void explicitTransientHttpResponsesWaitWhileTheRequestsOwnFaultsFail() {
    assigned();
    for (int status : new int[] {500, 502, 503, 504, 408, 429}) {
      doThrow(new ProviderException("X", "x", null, ProviderFailure.http(status))).when(executor).run(any());
      assertThat(waitReason()).as("HTTP %d", status).isEqualTo(WaitReason.MODEL_UNAVAILABLE);
    }
    doThrow(new ProviderException("X", "x", null, ProviderFailure.of(ProviderFailureCategory.TRANSPORT_FAILURE)))
        .when(executor).run(any());
    assertThatThrownBy(() -> model.invoke(KEY, PAYLOAD)).isInstanceOf(InferenceOutcomeUnknownException.class);
    doThrow(new ModelUnavailableException("falló", new ProviderException("X", "x", null, ProviderFailure.http(502))))
        .when(executor).run(any());
    assertThat(waitReason()).isEqualTo(WaitReason.MODEL_UNAVAILABLE);

    for (int status : new int[] {400, 401, 403, 404, 422}) {
      doThrow(new ProviderException("X", "x", null, ProviderFailure.http(status))).when(executor).run(any());
      assertThatThrownBy(() -> model.invoke(KEY, PAYLOAD)).as("HTTP %d", status)
          .isInstanceOf(InferenceProviderRejectedException.class);
    }
  }

  @Test
  void failuresWithoutAnHttpResponseNeverAuthorizeABlindRetry() {
    assigned();
    for (var category : new ProviderFailureCategory[] {ProviderFailureCategory.UNKNOWN,
        ProviderFailureCategory.TIMEOUT, ProviderFailureCategory.TRANSPORT_FAILURE,
        ProviderFailureCategory.PROVIDER_FAILURE}) {
      doThrow(new ProviderException("X", "secret", null, ProviderFailure.of(category))).when(executor).run(any());
      assertThatThrownBy(() -> model.invoke(KEY, PAYLOAD)).as("%s", category)
          .isInstanceOf(InferenceOutcomeUnknownException.class).hasMessage(category.name());
    }
  }

  @Test
  void theFailureSummaryCarriesOnlyTheStatusAndCategory() {
    assigned();
    doThrow(new ProviderException("X", "secreto del proveedor", null, ProviderFailure.http(502)))
        .when(executor).run(any());
    var waiting = catchThrowableOfType(InferenceProviderUnavailableException.class, () -> model.invoke(KEY, PAYLOAD));
    assertThat(waiting.summary()).isEqualTo("HTTP 502 (PROVIDER_FAILURE)").doesNotContain("secreto");
    assertThat(waiting.rateLimited()).isFalse();

    doThrow(new ProviderException("X", "secreto", null, ProviderFailure.http(429))).when(executor).run(any());
    var limited = catchThrowableOfType(InferenceProviderUnavailableException.class, () -> model.invoke(KEY, PAYLOAD));
    assertThat(limited.summary()).isEqualTo("HTTP 429 (CAPACITY_LIMITED)");
    assertThat(limited.rateLimited()).isTrue();

    doThrow(new ProviderException("X", "secreto", null, ProviderFailure.http(422))).when(executor).run(any());
    var rejected = catchThrowableOfType(InferenceProviderRejectedException.class, () -> model.invoke(KEY, PAYLOAD));
    assertThat(rejected.summary()).isEqualTo("HTTP 422 (INVALID_REQUEST)");

    doThrow(new IllegalStateException("secreto")).when(executor).run(any());
    var bare = catchThrowableOfType(InferenceOutcomeUnknownException.class, () -> model.invoke(KEY, PAYLOAD));
    assertThat(bare.getMessage()).isEqualTo("IllegalStateException").doesNotContain("secreto");

    doThrow(new ProviderException("X", "x", null, ProviderFailure.of(ProviderFailureCategory.TRANSPORT_FAILURE)))
        .when(executor).run(any());
    var transport = catchThrowableOfType(InferenceOutcomeUnknownException.class,
        () -> model.invoke(KEY, PAYLOAD));
    assertThat(transport.getMessage()).isEqualTo("TRANSPORT_FAILURE");
  }

  @Test
  void whatTheProviderDidNotGenerateAndCanBeRetriedWaitsInsteadOfFailing() {
    assigned();
    doThrow(new ProviderUnavailableException("breaker abierto")).when(executor).run(any());
    assertThat(waitReason()).isEqualTo(WaitReason.MODEL_UNAVAILABLE);

    doThrow(new ModelUnavailableException("falló", rateLimit(false))).when(executor).run(any());
    assertThat(waitReason()).isEqualTo(WaitReason.MODEL_UNAVAILABLE);

    doThrow(new BudgetExceededException(ModelFunction.PRACTICAL_GRADER, "agotado")).when(executor).run(any());
    assertThat(waitReason()).isEqualTo(WaitReason.BUDGET_EXHAUSTED);

    doThrow(new ModelUnavailableException("falló", rateLimit(true))).when(executor).run(any());
    assertThatThrownBy(() -> model.invoke(KEY, PAYLOAD)).isInstanceOf(InferenceProviderRejectedException.class);
    doThrow(new ProviderException("PROVIDER_HTTP_400", "x", null,
        ProviderFailure.http(400))).when(executor).run(any());
    assertThatThrownBy(() -> model.invoke(KEY, PAYLOAD)).isInstanceOf(InferenceProviderRejectedException.class);
  }

  @Test
  void onlyItsOwnOpenBreakerHoldsTheDispatchBack() {
    assertThat(model.ready(COURSE)).isTrue();
    assigned();
    when(executor.breakerState("fake|practical_grader")).thenReturn(Optional.empty());
    assertThat(model.ready(COURSE)).isTrue();

    when(executor.breakerState("fake|practical_grader")).thenReturn(Optional.of(CircuitBreaker.State.OPEN));
    assertThat(model.ready(COURSE)).isFalse();

    when(executor.breakerState("fake|practical_grader")).thenReturn(Optional.of(CircuitBreaker.State.HALF_OPEN));
    assertThat(model.ready(COURSE)).isTrue();
  }

  private WaitReason waitReason() {
    try {
      model.invoke(KEY, PAYLOAD);
    } catch (InferenceProviderUnavailableException waiting) {
      return waiting.reason();
    }
    throw new AssertionError("se esperaba una espera");
  }

  private static ProviderException rateLimit(boolean quotaGone) {
    return new ProviderException("PROVIDER_INVOCATION_FAILED", "x", null,
        new ProviderFailure(ProviderFailureCategory.CAPACITY_LIMITED, 429, quotaGone));
  }

  @Test
  void theLimitsBoundTheRequestedValues() {
    var limits = new PracticalInferenceLimits(10, Duration.ofSeconds(5));

    assertThat(limits.outputTokens(null)).isEqualTo(10);
    assertThat(limits.outputTokens(4)).isEqualTo(4);
    assertThat(limits.timeout(null)).isEqualTo(Duration.ofSeconds(5));
    assertThat(limits.timeout(1000L)).isEqualTo(Duration.ofSeconds(1));
    assertThat(limits.outputTokens(11)).isEqualTo(10);
    assertThat(limits.timeout(6000L)).isEqualTo(Duration.ofSeconds(5));
    assertThatThrownBy(() -> new PracticalInferenceLimits(0, Duration.ofSeconds(1)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new PracticalInferenceLimits(1, Duration.ZERO))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
