package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.List;
import java.util.UUID;

/** Ordered candidate configuration and its live, non-secret state. */
public interface ModelCandidateChainPort {
  /** @param function configured function. @return immutable candidate chain. */
  RuntimeChain loadRuntime(ModelFunction function);

  /** @param deploymentId deployment identifier. @return live candidate state. */
  LiveCandidateState readLive(UUID deploymentId);

  record RuntimeChain(ModelFunction function, boolean enabled, List<ModelCandidate> candidates) {
    /** @param function configured function. @param enabled enabled flag. @param candidates ordered candidates. */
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
