package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderAvailabilityPort;
import java.util.Locale;
import org.springframework.stereotype.Service;

/** Revalida un candidato del snapshot antes de un futuro intento de TUTOR. */
@Service
public class CandidateEligibilityService {
  /** Puerto de estado de candidatos. */
  private final ModelCandidateChainPort chains;
  /** Providers instalados. */
  private final ProviderAvailabilityPort providers;

  /** @param chainsParam puerto de estado de candidatos
   * @param providersParam providers instalados */
  public CandidateEligibilityService(ModelCandidateChainPort chainsParam, ProviderAvailabilityPort providersParam) {
    this.chains = chainsParam;
    this.providers = providersParam;
  }

  /** @param candidate candidato del snapshot
   * @return true si el estado vivo permanece invocable */
  public boolean isEligible(ModelCandidateChainPort.ModelCandidate candidate) {
    var live = chains.readLive(candidate.deployment().id());
    if (!live.deploymentExists() || !"ENABLED".equals(live.deploymentState())
        || !live.credentialExists() || !"ACTIVE".equals(live.credentialState())) {
      return false;
    }
    if (!candidate.credentialId().equals(live.credentialId())
        || !same(candidate.deployment().provider(), live.providerKey())
        || !candidate.deployment().modelId().equals(live.modelId())
        || !same(live.providerKey(), live.credentialProviderKey())) {
      return false;
    }
    return providers.isInstalled(live.providerKey());
  }

  private static boolean same(String left, String right) {
    return left != null && right != null && left.toLowerCase(Locale.ROOT).equals(right.toLowerCase(Locale.ROOT));
  }
}
