package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.List;
import java.util.UUID;

/** Configuración ordenada de candidatos y su estado vivo no sensible. */
public interface ModelCandidateChainPort {
  /** @param function función configurada
   * @return cadena inmutable de candidatos */
  RuntimeChain loadRuntime(ModelFunction function);

  /** ADR-027: cadena del curso si la reemplazó; si no, la global.
   * @param function función
   * @param courseCohortId curso de la llamada, o {@code null}
   * @return la cadena que rige */
  default RuntimeChain loadRuntime(ModelFunction function, UUID courseCohortId) {
    return loadRuntime(function);
  }

  /** @param deploymentId identificador del deployment
   * @return estado vivo del candidato */
  LiveCandidateState readLive(UUID deploymentId);

  record RuntimeChain(ModelFunction function, boolean enabled, List<ModelCandidate> candidates) {
    /** Vuelve inmutable la lista de candidatos. */
    public RuntimeChain {
      candidates = List.copyOf(candidates);
    }
  }

  record ModelCandidate(int priority, ModelDeploymentSummary deployment, UUID credentialId) { }

  record LiveCandidateState(
      boolean deploymentExists,
      String deploymentState,
      UUID credentialId,
      String providerKey,
      String modelId,
      boolean credentialExists,
      String credentialState,
      String credentialProviderKey) { }
}
