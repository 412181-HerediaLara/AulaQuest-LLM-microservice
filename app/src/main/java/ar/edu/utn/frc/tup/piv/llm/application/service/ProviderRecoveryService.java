package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionFallbackPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionProviderPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Recuperación de proveedores no evaluadores al volver a estar
 * disponibles (D-91). Consulta health del principal, conmuta una
 * vez bajo lock lógico y registra RECOVERY sin duplicar auditoría.
 */
@Service
public class ProviderRecoveryService {

  /** Registrador de eventos de diagnóstico. */
  private static final Logger LOG = LoggerFactory.getLogger(ProviderRecoveryService.class);

  /** Repositorio de fallbacks y auditoría de conmutación. */
  private final FunctionFallbackPort fallbackRepository;
  /** Repositorio de asignación función a modelo. */
  private final FunctionModelAssignmentPort functionModelConfigRepository;
  /** Puerto de proveedores de función y verificación de disponibilidad. */
  private final FunctionProviderPort functionProviderPort;

  /** Locks lógicos por función para garantizar conmutación atómica / única. */
  private final Map<ModelFunction, Object> functionLocks = new ConcurrentHashMap<>();

  /** @param fallbackRepositoryParam repositorio de fallbacks
   * @param functionModelConfigRepositoryParam config función->modelo
   * @param functionProviderPortParam puerto de proveedores */
  public ProviderRecoveryService(
      FunctionFallbackPort fallbackRepositoryParam,
      FunctionModelAssignmentPort functionModelConfigRepositoryParam,
      FunctionProviderPort functionProviderPortParam) {
    this.fallbackRepository = Objects.requireNonNull(fallbackRepositoryParam, "fallbackRepository is required");
    this.functionModelConfigRepository = Objects.requireNonNull(
        functionModelConfigRepositoryParam, "functionModelConfigRepository is required");
    this.functionProviderPort = Objects.requireNonNull(functionProviderPortParam, "functionProviderPort is required");
  }

  /** @param function función a recuperar (NO EVALUATOR)
   * @param fallbackDeploymentId deployment de fallback en uso
   * @param principalDeploymentId deployment principal a restaurar
   * @param reason motivo seguro de la recuperación
   * @param caller identidad con requestId y traceparent
   * @return true si se recuperó el principal; false si no aplicó */
  public boolean recoverIfAvailable(
      ModelFunction function,
      UUID fallbackDeploymentId,
      UUID principalDeploymentId,
      String reason,
      CallerIdentity caller) {

    if (function == ModelFunction.EVALUATOR) {
      throw new IllegalStateException("EVALUATOR_FALLBACK_FORBIDDEN");
    }

    if (principalDeploymentId == null) {
      return false;
    }

    Object lock = functionLocks.computeIfAbsent(function, k -> new Object());
    synchronized (lock) {
      // 1. Verificar si el principal ya está configurado/activo como primario
      Optional<UUID> currentDeploymentId = functionModelConfigRepository.findDeploymentId(function);
      if (currentDeploymentId.isPresent() && principalDeploymentId.equals(currentDeploymentId.get())) {
        LOG.debug("Función {} ya tiene activo el deployment principal {}. Sin acción (idempotente).",
            function, principalDeploymentId);
        return false;
      }

      // 2. Verificar health/disponibilidad del principal
      Optional<ModelDeploymentSummary> principalSummary =
          functionProviderPort.resolveDeployment(principalDeploymentId);
      if (principalSummary.isEmpty() || !"ENABLED".equalsIgnoreCase(principalSummary.get().state())) {
        return false;
      }

      if (!functionProviderPort.isAvailable(principalDeploymentId)) {
        return false;
      }

      // 3. Conmutar bajo lock lógico: restaurar principal en
      // function_model_config
      CallerIdentity effectiveCaller = caller != null
          ? caller
          : new CallerIdentity("llm-service", null, null, null);
      functionModelConfigRepository.upsert(function, principalDeploymentId, effectiveCaller);

      // 4. Registrar RECOVERY en la auditoría existente
      String safeReason = (reason != null && !reason.isBlank()) ? reason : "Primary deployment recovered";
      fallbackRepository.recordSwitch(
          function,
          "RECOVERY",
          fallbackDeploymentId,
          principalDeploymentId,
          safeReason);

      LOG.info("Recuperación ejecutada exitosamente para función {}: {} -> {} [req={}, trace={}]",
          function, fallbackDeploymentId, principalDeploymentId,
          effectiveCaller.requestId(), effectiveCaller.traceparent());

      return true;
    }
  }
}
