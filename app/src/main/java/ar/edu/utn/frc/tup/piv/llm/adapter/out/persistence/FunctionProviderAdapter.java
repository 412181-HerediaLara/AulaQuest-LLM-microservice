package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionProviderPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Adaptador que implementa {@link FunctionProviderPort} delegando en
 * {@code FunctionModelConfigRepository} y {@code ModelDeploymentRepository}.
 */
@Component
public final class FunctionProviderAdapter implements FunctionProviderPort {

  /** Repositorio de configuración de función y modelo asignado. */
  private final FunctionModelConfigRepository functionModelConfigRepository;
  /** Repositorio de despliegues de modelos. */
  private final ModelDeploymentRepository modelDeploymentRepository;

  /**
   * @param functionModelConfigRepositoryParam repositorio de configuración
   * @param modelDeploymentRepositoryParam repositorio de despliegues
   */
  public FunctionProviderAdapter(
      FunctionModelConfigRepository functionModelConfigRepositoryParam,
      ModelDeploymentRepository modelDeploymentRepositoryParam) {
    this.functionModelConfigRepository = Objects.requireNonNull(
        functionModelConfigRepositoryParam, "functionModelConfigRepository is required");
    this.modelDeploymentRepository = Objects.requireNonNull(
        modelDeploymentRepositoryParam, "modelDeploymentRepository is required");
  }

  @Override
  public Optional<ModelDeploymentSummary> resolvePrimaryDeployment(ModelFunction function) {
    return functionModelConfigRepository.find(function)
        .flatMap(config -> modelDeploymentRepository.byId(config.modelDeploymentId()));
  }

  @Override
  public Optional<ModelDeploymentSummary> resolveDeployment(UUID deploymentId) {
    return modelDeploymentRepository.byId(deploymentId);
  }

  @Override
  public boolean isAvailable(UUID deploymentId) {
    return modelDeploymentRepository.byId(deploymentId)
        .map(dep -> "ENABLED".equalsIgnoreCase(dep.state()))
        .orElse(false);
  }
}
