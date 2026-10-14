package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionFallbackPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionProviderPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Implementa la selección de fallback SOLO para funciones distintas de EVALUATOR (D-89, D-90).
 * Filtra deployment habilitado/capacidad, recorre prioridad de FunctionFallbackRepository,
 * registra la decisión (FALLBACK) en la auditoría existente de conmutación de proveedor,
 * y propaga traceparent/X-Request-Id.
 * Rechaza con RFC 7807 EVALUATOR_FALLBACK_FORBIDDEN si se intenta usar para EVALUATOR.
 */
@Service
@SuppressWarnings("PMD.CommentSize")
public class NonEvaluatorProviderSelector {

  /** Registrador de eventos de diagnóstico. */
  private static final Logger LOG = LoggerFactory.getLogger(NonEvaluatorProviderSelector.class);

  /** Repositorio de configuración y prioridades de fallback. */
  private final FunctionFallbackPort fallbackRepository;
  /** Puerto de proveedores de función y resolución de disponibilidad. */
  private final FunctionProviderPort functionProviderPort;

  /**
   * @param fallbackRepositoryParam repositorio de prioridades y auditoría de fallbacks
   * @param functionProviderPortParam puerto de resolución de despliegues y disponibilidad
   */
  public NonEvaluatorProviderSelector(
      FunctionFallbackPort fallbackRepositoryParam,
      FunctionProviderPort functionProviderPortParam) {
    this.fallbackRepository = Objects.requireNonNull(fallbackRepositoryParam, "fallbackRepository is required");
    this.functionProviderPort = Objects.requireNonNull(functionProviderPortParam, "functionProviderPort is required");
  }

  /**
   * Selecciona el primer deployment de fallback habilitado y disponible para una función no evaluadora.
   *
   * @param function función de IA solicitada (NO EVALUATOR)
   * @param primaryDeploymentId id del deployment principal fallido
   * @param reason motivo seguro del fallo
   * @param requestId identificador de correlación HTTP
   * @param traceparent identificador de traza W3C
   * @return deployment de fallback seleccionado, o empty si no hay ninguno elegible
   * @throws IllegalStateException con EVALUATOR_FALLBACK_FORBIDDEN si function es EVALUATOR
   */
  public Optional<ModelDeploymentSummary> selectFallback(
      ModelFunction function,
      UUID primaryDeploymentId,
      String reason,
      String requestId,
      String traceparent) {

    if (function == ModelFunction.EVALUATOR) {
      throw new IllegalStateException("EVALUATOR_FALLBACK_FORBIDDEN");
    }

    List<UUID> fallbackDeploymentIds = fallbackRepository.findFallbackDeployments(function);
    if (fallbackDeploymentIds == null) {
      return Optional.empty();
    }

    return fallbackDeploymentIds.stream()
        .filter(candidateId -> candidateId != null && !candidateId.equals(primaryDeploymentId))
        .map(this::resolveEligibleCandidate)
        .flatMap(Optional::stream)
        .findFirst()
        .map(summary -> auditAndReturn(function, primaryDeploymentId, summary, reason, requestId, traceparent));
  }

  private Optional<ModelDeploymentSummary> resolveEligibleCandidate(UUID candidateId) {
    Optional<ModelDeploymentSummary> candidate = functionProviderPort.resolveDeployment(candidateId);
    if (candidate.isEmpty()) {
      return Optional.empty();
    }
    ModelDeploymentSummary summary = candidate.get();
    if (!"ENABLED".equalsIgnoreCase(summary.state()) || !functionProviderPort.isAvailable(candidateId)) {
      return Optional.empty();
    }
    return Optional.of(summary);
  }

  private ModelDeploymentSummary auditAndReturn(
      ModelFunction function,
      UUID primaryDeploymentId,
      ModelDeploymentSummary summary,
      String reason,
      String requestId,
      String traceparent) {
    String safeReason = (reason != null && !reason.isBlank()) ? reason : "Primary deployment unavailable";
    fallbackRepository.recordSwitch(
        function,
        "FALLBACK",
        primaryDeploymentId,
        summary.id(),
        safeReason);

    LOG.info("Fallback seleccionado para funcion {} -> {} [req={}, trace={}]",
        function, summary.id(), requestId, traceparent);
    return summary;
  }
}
