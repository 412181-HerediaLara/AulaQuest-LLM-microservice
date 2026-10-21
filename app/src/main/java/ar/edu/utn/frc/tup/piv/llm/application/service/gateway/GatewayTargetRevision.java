package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import java.util.Locale;
import org.springframework.stereotype.Component;

/** Aísla la revisión pública de key del algoritmo de ejecución y retries. */
@Component
public final class GatewayTargetRevision {
  /** Catálogo público; null únicamente en constructores históricos. */
  private final ProviderCredentialPort credentials;

  /** @param credentialsParam catálogo, sin acceso a secretos */
  public GatewayTargetRevision(ProviderCredentialPort credentialsParam) {
    credentials = credentialsParam;
  }

  /** @param <T> resultado
   * @param spec destino de esta ejecución
   * @return snapshot de revisión para el breaker */
  public <T> GatewayExecutor.Spec<T> resolve(GatewayExecutor.Spec<T> spec) {
    if (credentials == null || spec.credentialId() == null || spec.target().revision() != null) {
      return spec;
    }
    String revision = credentials.get(spec.credentialId()).map(CredentialRevision::of).orElse(null);
    return new GatewayExecutor.Spec<>(new GatewayExecutor.Target(spec.function(), spec.provider(), spec.model(),
        spec.credentialId(), revision), spec.execution(), spec.failure(), spec.attribution());
  }

  /** @param target destino y revisión capturados
   * @return identidad técnica del breaker, sin secretos */
  static String breakerKey(GatewayExecutor.Target target) {
    String normalized = target.provider() == null ? "" : target.provider().toLowerCase(Locale.ROOT);
    return target.credentialId() == null ? normalized : normalized + ":" + target.credentialId()
        + (target.revision() == null ? "" : ":" + target.revision());
  }
}
