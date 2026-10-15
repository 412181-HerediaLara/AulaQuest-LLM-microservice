package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.FunctionModelConfiguration;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.UUID;
import java.util.Optional;

/** Persiste la asignación principal de una función de IA. */
public interface FunctionModelAssignmentPort {
  /** Finds the primary deployment assigned to a function.
   * @param function function whose primary deployment is requested
   * @return assigned deployment identifier, when configured */
  Optional<UUID> findDeploymentId(ModelFunction function);

  /** @param function function whose configuration is requested
   * @return assignment and enabled state when configured */
  Optional<FunctionModelConfiguration> findConfiguration(ModelFunction function);
  /** @param function función a consultar.
   * @return si la función está habilitada.
   * @throws IllegalStateException si no tiene una configuración persistida. */
  boolean enabled(ModelFunction function);

  /** @param function función a asignar.
   * @param deploymentId deployment principal.
   * @param actor identidad administrativa. */
  void upsert(ModelFunction function, UUID deploymentId, CallerIdentity actor);

  /** @param function función a asignar.
   * @param deploymentId deployment principal.
   * @param actor identidad administrativa. */
  void upsertPreservingEnabled(ModelFunction function, UUID deploymentId, CallerIdentity actor);
}
