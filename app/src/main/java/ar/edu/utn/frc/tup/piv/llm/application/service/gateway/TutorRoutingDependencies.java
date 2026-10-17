package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CredentialPrefetchPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CandidateEligibilityService;
import org.springframework.stereotype.Component;

/** Dependencias propias del recorrido TUTOR.
 * @param chains cadena administrativa
 * @param eligibility revalidación del candidato
 * @param observability auditoría y métricas
 * @param prefetch precarga de la key antes del plazo (HU 10088), o nula */
@Component
public record TutorRoutingDependencies(ModelCandidateChainPort chains,
    CandidateEligibilityService eligibility, RoutingObservability observability,
    CredentialPrefetchPort prefetch) {

  /** Constructor que usa Spring. */
  @org.springframework.beans.factory.annotation.Autowired
  public TutorRoutingDependencies { }

  /** Sin precarga de keys.
   * @param chainsParam cadena administrativa
   * @param eligibilityParam revalidación del candidato
   * @param observabilityParam auditoría y métricas */
  public TutorRoutingDependencies(ModelCandidateChainPort chainsParam,
      CandidateEligibilityService eligibilityParam, RoutingObservability observabilityParam) {
    this(chainsParam, eligibilityParam, observabilityParam, null);
  }
}
