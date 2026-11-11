package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.Credential;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialSecrets;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialStatus;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyRouting;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.ProviderCostScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.ProviderCostSession;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyNotAllowedException;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/** El control único de la key personal y lo que no cuenta para la plataforma. */
class GatewayPersonalKeyTest {
  private static final UUID CREDENTIAL = UUID.randomUUID();
  private static final UUID TEACHER = UUID.randomUUID();
  private static final UUID COURSE = UUID.randomUUID();
  private static final AiCallAttribution TUTOR = new AiCallAttribution(AiCallDomain.TUTOR, COURSE, UUID.randomUUID());

  private final ProviderCredentialPort credentials = mock(ProviderCredentialPort.class);
  private final PersonalKeyRouting personalKeys = mock(PersonalKeyRouting.class);

  @Test
  void anActivatedPersonalKeyIsDispatchedAsAPersonalCallAndKeepsItsRevision() {
    when(credentials.get(CREDENTIAL)).thenReturn(Optional.of(credential(TEACHER)));
    when(personalKeys.admits(TUTOR, ModelFunction.TUTOR, CREDENTIAL, TEACHER)).thenReturn(true);
    var revisions = new GatewayTargetRevision(credentials, Optional.of(personalKeys));

    String revision = revisions.dispatch(spec(TUTOR, null), resolved -> {
      assertThat(PersonalKeyCall.active()).isTrue();
      return resolved.target().revision();
    });

    assertThat(revision).isNotBlank();
    assertThat(PersonalKeyCall.active()).isFalse();
  }

  @Test
  void aPersonalKeyNotActivatedForTheCallNeverLeaves() {
    when(credentials.get(CREDENTIAL)).thenReturn(Optional.of(credential(TEACHER)));
    var evaluator = new AiCallAttribution(AiCallDomain.EVALUATOR, COURSE, null);
    var revisions = new GatewayTargetRevision(credentials, Optional.of(personalKeys));

    assertThatThrownBy(() -> revisions.resolve(spec(evaluator, null)))
        .isInstanceOf(PersonalKeyNotAllowedException.class);
    assertThatThrownBy(() -> revisions.dispatch(spec(evaluator, null), resolved -> "never"))
        .isInstanceOf(PersonalKeyNotAllowedException.class);
    assertThatThrownBy(() -> new GatewayTargetRevision(credentials).resolve(spec(TUTOR, null)))
        .isInstanceOf(PersonalKeyNotAllowedException.class);
  }

  @Test
  void aSystemKeyKeepsTheSpecItAlreadyResolvedAndIsNotAPersonalCall() {
    when(credentials.get(CREDENTIAL)).thenReturn(Optional.of(credential(null)));
    var revisions = new GatewayTargetRevision(credentials, Optional.of(personalKeys));
    var withRevision = spec(TUTOR, "r1");

    assertThat(revisions.resolve(withRevision)).isSameAs(withRevision);
    assertThat(revisions.dispatch(spec(TUTOR, null), resolved -> String.valueOf(PersonalKeyCall.active())))
        .isEqualTo("false");
    verify(personalKeys, never()).admits(any(), any(), any(), any());
  }

  @Test
  void aPersonalCallSkipsPlatformCapsAndRunsOutsideTheCourseLedger() {
    var budget = new GatewayBudget();
    budget.setLimit(ModelFunction.GENERATOR, new GatewayBudget.Limit(0, java.math.BigDecimal.ZERO));
    var insideCall = new AtomicReference<ProviderCostSession>();
    var outer = mock(ProviderCostSession.class);

    String result = ProviderCostScope.with(outer, () -> PersonalKeyCall.with(() -> {
      budget.check(ModelFunction.GENERATOR);
      budget.record(ModelFunction.GENERATOR, java.math.BigDecimal.TEN);
      insideCall.set(ProviderCostScope.current());
      return "ok";
    }));

    assertThat(result).isEqualTo("ok");
    assertThat(insideCall.get()).isNull();
    assertThat(ProviderCostScope.current()).isNull();
    assertThat(budget.snapshot(ModelFunction.GENERATOR).calls()).isZero();
    assertThatThrownBy(() -> budget.check(ModelFunction.GENERATOR))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException.class);
  }

  @Test
  void nestedPersonalCallsRestoreTheOuterState() {
    PersonalKeyCall.with(() -> PersonalKeyCall.with(() -> "inner"));
    assertThat(PersonalKeyCall.active()).isFalse();
    assertThat(PersonalKeyCall.with(() -> PersonalKeyCall.with(() -> "inner") + PersonalKeyCall.active()))
        .isEqualTo("innertrue");
  }

  @Test
  void aSystemCallThroughTheExecutorStillChecksAndRecordsThePlatformCap() {
    var budget = spy(new GatewayBudget());
    var executor = new GatewayExecutor(GatewayPolicy.disabled(), budget, new GatewayUsageLog());

    executor.run(new GatewayExecutor.Spec<>(new GatewayExecutor.Target(ModelFunction.GENERATOR, "fake", "m"),
        execution(() -> "ok"), failure()));

    verify(budget).admit(ModelFunction.GENERATOR);
    verify(budget).record(any(), any(), org.mockito.ArgumentMatchers.anyLong());
  }

  private static GatewayExecutor.Spec<String> spec(AiCallAttribution attribution, String revision) {
    return new GatewayExecutor.Spec<>(new GatewayExecutor.Target(ModelFunction.TUTOR, "fake", "m", CREDENTIAL,
        revision), execution(() -> "ok"), failure(), attribution);
  }

  private static GatewayExecutor.Execution<String> execution(java.util.function.Supplier<String> call) {
    return new GatewayExecutor.Execution<>(1, Duration.ofSeconds(1),
        new GatewayExecutor.Callbacks<>(call, text -> new int[] {1, 1}, text -> { }));
  }

  private static GatewayExecutor.FailurePolicy failure() {
    return new GatewayExecutor.FailurePolicy("timeout", "falló", ModelTimeoutException::new, false);
  }

  private static Credential credential(UUID owner) {
    return new Credential(new CredentialIdentity(CREDENTIAL, "fake", "Mi key"),
        new CredentialSecrets(null, null, "****", "tpi/g03/llm-providers/users/x", 1),
        new CredentialStatus(Map.of(), "ACTIVE", Instant.EPOCH, null, null, owner));
  }
}
