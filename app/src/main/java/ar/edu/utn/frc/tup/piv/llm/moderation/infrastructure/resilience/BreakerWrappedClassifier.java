package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.resilience;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationClassifierPort;

/** Envuelve un clasificador con el breaker de su proveedor (H04-04): sin esto el
 * router llamaba directo y el breaker nunca se abría. Aplica breaker y timeout
 * de 300 ms vía {@link ModerationProviderResilience#execute}. */
public class BreakerWrappedClassifier implements ModerationClassifierPort {

  /** Id del proveedor (clave del breaker). */
  private final String provider;
  /** Clasificador real. */
  private final ModerationClassifierPort delegate;
  /** Breakers y timeouts por proveedor. */
  private final ModerationProviderResilience resilience;

  /** @param providerParam id del proveedor
   * @param delegateParam clasificador real
   * @param resilienceParam breakers y timeouts por proveedor */
  public BreakerWrappedClassifier(
      String providerParam,
      ModerationClassifierPort delegateParam,
      ModerationProviderResilience resilienceParam) {
    this.provider = providerParam;
    this.delegate = delegateParam;
    this.resilience = resilienceParam;
  }

  /** No pensado para extensión.
   * @param request candidato y contexto
   * @return resultado del proveedor
   * @throws IllegalStateException si el breaker está abierto o venció el timeout */
  @Override
  public ClassificationResult classify(ClassificationRequest request) {
    ClassificationResult result = resilience.execute(provider, () -> delegate.classify(request));
    if (result == null) {
      throw new IllegalStateException(
          "Proveedor '" + provider + "' no disponible (breaker abierto o timeout)");
    }
    return result;
  }

  /** No pensado para extensión.
   * @return id del proveedor envuelto */
  @Override
  public String providerId() {
    return provider;
  }
}
