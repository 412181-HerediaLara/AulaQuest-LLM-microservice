package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionFallbackRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionProviderPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class NonEvaluatorProviderSelectorTest {

  private FunctionFallbackRepository fallbackRepository;
  private FunctionProviderPort functionProviderPort;
  private FunctionModelConfigRepository functionModelConfigRepository;
  private NonEvaluatorProviderSelector selector;
  private ProviderRecoveryService recoveryService;

  @BeforeEach
  void setUp() {
    fallbackRepository = mock(FunctionFallbackRepository.class);
    functionProviderPort = mock(FunctionProviderPort.class);
    functionModelConfigRepository = mock(FunctionModelConfigRepository.class);

    selector = new NonEvaluatorProviderSelector(fallbackRepository, functionProviderPort);
    recoveryService = new ProviderRecoveryService(
        fallbackRepository, functionModelConfigRepository, functionProviderPort);
  }

  @Test
  @DisplayName("EvaluatorDeploymentPort: rechaza explícitamente cualquier fallback para la función EVALUATOR (D-88)")
  void evaluatorDeploymentPort_rejectsFallbackForEvaluator() {
    EvaluatorDeploymentPort evaluatorPort = new EvaluatorDeploymentPort() {
      @Override
      public Optional<ModelDeploymentSummary> resolveActiveEvaluator() {
        return Optional.of(new ModelDeploymentSummary(
            UUID.randomUUID(), "mock-provider", "eval-model", "1.0", "ENABLED"));
      }

      @Override
      public Optional<ModelDeploymentSummary> resolveDeployment(UUID deploymentId) {
        return Optional.empty();
      }
    };

    UUID currentId = UUID.randomUUID();
    assertThatThrownBy(() -> evaluatorPort.resolveEvaluatorFallback(currentId))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("EVALUATOR_FALLBACK_FORBIDDEN");
  }

  @Test
  @DisplayName("NonEvaluatorProviderSelector: rechaza fallback para la función EVALUATOR")
  void selector_rejectsFallbackForEvaluator() {
    UUID primaryId = UUID.randomUUID();
    assertThatThrownBy(() -> selector.selectFallback(
        ModelFunction.EVALUATOR, primaryId, "timeout", "req-1", "trace-1"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("EVALUATOR_FALLBACK_FORBIDDEN");

    verify(fallbackRepository, never()).findFallbackDeployments(any());
    verify(fallbackRepository, never()).recordSwitch(any(), any(), any(), any(), any());
  }

  @Test
  @DisplayName("NonEvaluatorProviderSelector: selecciona primer fallback habilitado y disponible y audita FALLBACK")
  void selector_selectsFirstEligibleFallbackAndAudits() {
    UUID primaryId = UUID.randomUUID();
    UUID fallback1 = UUID.randomUUID();
    UUID fallback2 = UUID.randomUUID();

    when(fallbackRepository.findFallbackDeployments(ModelFunction.TUTOR))
        .thenReturn(List.of(fallback1, fallback2));

    // fallback1 disabled
    when(functionProviderPort.resolveDeployment(fallback1))
        .thenReturn(Optional.of(new ModelDeploymentSummary(
            fallback1, "prov1", "mod1", "v1", "DISABLED")));

    // fallback2 enabled and available
    when(functionProviderPort.resolveDeployment(fallback2))
        .thenReturn(Optional.of(new ModelDeploymentSummary(
            fallback2, "prov2", "mod2", "v2", "ENABLED")));
    when(functionProviderPort.isAvailable(fallback2)).thenReturn(true);

    Optional<ModelDeploymentSummary> selected = selector.selectFallback(
        ModelFunction.TUTOR, primaryId, "Primary provider 500 error", "req-123", "00-trace-01");

    assertThat(selected).isPresent();
    assertThat(selected.get().id()).isEqualTo(fallback2);

    verify(fallbackRepository).recordSwitch(
        ModelFunction.TUTOR,
        "FALLBACK",
        primaryId,
        fallback2,
        "Primary provider 500 error");
  }

  @Test
  @DisplayName("NonEvaluatorProviderSelector: retorna empty si no hay fallbacks disponibles")
  void selector_returnsEmptyWhenNoFallbackAvailable() {
    UUID primaryId = UUID.randomUUID();
    UUID fallback1 = UUID.randomUUID();

    when(fallbackRepository.findFallbackDeployments(ModelFunction.GENERATOR))
        .thenReturn(List.of(fallback1));
    when(functionProviderPort.resolveDeployment(fallback1))
        .thenReturn(Optional.of(new ModelDeploymentSummary(
            fallback1, "prov1", "mod1", "v1", "ENABLED")));
    when(functionProviderPort.isAvailable(fallback1)).thenReturn(false);

    Optional<ModelDeploymentSummary> selected = selector.selectFallback(
        ModelFunction.GENERATOR, primaryId, "timeout", "req-1", "trace-1");

    assertThat(selected).isEmpty();
    verify(fallbackRepository, never()).recordSwitch(any(), any(), any(), any(), any());
  }

  @Test
  @DisplayName("ProviderRecoveryService: rechaza recuperación para función EVALUATOR")
  void recoveryService_rejectsEvaluator() {
    CallerIdentity caller = new CallerIdentity("tutor", UUID.randomUUID(), "req-1", "trace-1");
    UUID fallbackId = UUID.randomUUID();
    UUID principalId = UUID.randomUUID();

    assertThatThrownBy(() -> recoveryService.recoverIfAvailable(
        ModelFunction.EVALUATOR, fallbackId, principalId, "recovered", caller))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("EVALUATOR_FALLBACK_FORBIDDEN");
  }

  @Test
  @DisplayName("ProviderRecoveryService: conmuta hacia principal disponible y audita RECOVERY")
  void recoveryService_switchesToAvailablePrincipalAndAudits() {
    CallerIdentity caller = new CallerIdentity("llm-service", UUID.randomUUID(), "req-10", "trace-10");
    UUID fallbackId = UUID.randomUUID();
    UUID principalId = UUID.randomUUID();

    // Actualmente configurado con el fallback
    when(functionModelConfigRepository.findDeploymentId(ModelFunction.MODERATOR)).thenReturn(Optional.of(fallbackId));

    // Principal está habilitado y disponible
    when(functionProviderPort.resolveDeployment(principalId))
        .thenReturn(Optional.of(new ModelDeploymentSummary(
            principalId, "provider-main", "model-main", "1.0", "ENABLED")));
    when(functionProviderPort.isAvailable(principalId)).thenReturn(true);

    boolean recovered = recoveryService.recoverIfAvailable(
        ModelFunction.MODERATOR, fallbackId, principalId, "Principal health check passed", caller);

    assertThat(recovered).isTrue();

    verify(functionModelConfigRepository).upsert(ModelFunction.MODERATOR, principalId, caller);
    verify(fallbackRepository).recordSwitch(
        ModelFunction.MODERATOR,
        "RECOVERY",
        fallbackId,
        principalId,
        "Principal health check passed");
  }

  @Test
  @DisplayName("ProviderRecoveryService: idempotencia - si principal ya está activo NO duplica conmutación ni auditoría")
  void recoveryService_isIdempotentWhenPrincipalAlreadyActive() {
    CallerIdentity caller = new CallerIdentity("llm-service", UUID.randomUUID(), "req-11", "trace-11");
    UUID fallbackId = UUID.randomUUID();
    UUID principalId = UUID.randomUUID();

    // Ya configurado con el principal
    when(functionModelConfigRepository.findDeploymentId(ModelFunction.TUTOR)).thenReturn(Optional.of(principalId));

    boolean recovered = recoveryService.recoverIfAvailable(
        ModelFunction.TUTOR, fallbackId, principalId, "recovery ping", caller);

    assertThat(recovered).isFalse();

    verify(functionModelConfigRepository, never()).upsert(any(), any(), any());
    verify(fallbackRepository, never()).recordSwitch(any(), any(), any(), any(), any());
    verify(functionProviderPort, never()).isAvailable(any());
  }

  @Test
  @DisplayName("ProviderRecoveryService: no conmuta si principal no está disponible")
  void recoveryService_doesNotSwitchIfPrincipalNotAvailable() {
    CallerIdentity caller = new CallerIdentity("llm-service", UUID.randomUUID(), "req-12", "trace-12");
    UUID fallbackId = UUID.randomUUID();
    UUID principalId = UUID.randomUUID();

    when(functionModelConfigRepository.findDeploymentId(ModelFunction.TUTOR)).thenReturn(Optional.of(fallbackId));
    when(functionProviderPort.resolveDeployment(principalId))
        .thenReturn(Optional.of(new ModelDeploymentSummary(
            principalId, "prov", "mod", "v1", "ENABLED")));
    when(functionProviderPort.isAvailable(principalId)).thenReturn(false);

    boolean recovered = recoveryService.recoverIfAvailable(
        ModelFunction.TUTOR, fallbackId, principalId, "ping", caller);

    assertThat(recovered).isFalse();
    verify(functionModelConfigRepository, never()).upsert(any(), any(), any());
    verify(fallbackRepository, never()).recordSwitch(any(), any(), any(), any(), any());
  }

  @Test
  @DisplayName("ProviderRecoveryService: retorna false si principalDeploymentId es null o estado no es ENABLED")
  void recoveryService_returnsFalseIfPrincipalNullOrNotEnabled() {
    assertThat(recoveryService.recoverIfAvailable(
        ModelFunction.TUTOR, UUID.randomUUID(), null, "ping", null)).isFalse();

    UUID principalId = UUID.randomUUID();
    when(functionModelConfigRepository.findDeploymentId(ModelFunction.TUTOR))
        .thenReturn(Optional.of(UUID.randomUUID()));
    when(functionProviderPort.resolveDeployment(principalId))
        .thenReturn(Optional.of(new ModelDeploymentSummary(principalId, "prov", "mod", "v1", "DISABLED")));

    assertThat(recoveryService.recoverIfAvailable(
        ModelFunction.TUTOR, UUID.randomUUID(), principalId, null, null)).isFalse();
  }
}
