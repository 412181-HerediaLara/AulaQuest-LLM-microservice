package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderAvailabilityPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.CredentialEconomicAvailability;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.ProviderCostScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.ProviderCostQuotes;
import org.springframework.beans.factory.annotation.Autowired;
import java.util.Locale;
import org.springframework.stereotype.Service;

/** Revalida un candidato del snapshot antes de un futuro intento de TUTOR. */
@Service
public class CandidateEligibilityService {
  /** Puerto de estado de candidatos. */
  private final ModelCandidateChainPort chains;
  /** Providers instalados. */
  private final ProviderAvailabilityPort providers;
  /** Filtro económico opt-in. */
  private final CredentialEconomicAvailability availability;
  /** Elegibilidad financiera solo dentro de una solicitud protegida. */
  private final ProviderCostQuotes quotes;

  /** @param chainsParam puerto de estado de candidatos
   * @param providersParam providers instalados */
  public CandidateEligibilityService(ModelCandidateChainPort chainsParam, ProviderAvailabilityPort providersParam) {
    this(chainsParam, providersParam, null, null);
  }

  /** @param chainsParam candidatos
   * @param providersParam adapters
   * @param availabilityParam suspensiones
   * @param quotesParam bindings */
  @Autowired
  public CandidateEligibilityService(ModelCandidateChainPort chainsParam, ProviderAvailabilityPort providersParam,
      CredentialEconomicAvailability availabilityParam, ProviderCostQuotes quotesParam) {
    this.chains = chainsParam;
    this.providers = providersParam;
    availability = availabilityParam;
    quotes = quotesParam;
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
    if (!providers.isInstalled(live.providerKey()) || availability != null && !availability.permits(candidate.credentialId())) {
      return false;
    }
    var session = ProviderCostScope.current();
    if (session == null || !session.filtersCandidates() || quotes == null) {
      return true;
    }
    if (!quotes.eligible(candidate.deployment().id())) {
      session.unpricedCandidate();
      return false;
    }
    return session.canAfford(quotes.candidateMaximum(candidate.deployment().id()));
  }

  private static boolean same(String left, String right) {
    return left != null && right != null && left.toLowerCase(Locale.ROOT).equals(right.toLowerCase(Locale.ROOT));
  }
}
