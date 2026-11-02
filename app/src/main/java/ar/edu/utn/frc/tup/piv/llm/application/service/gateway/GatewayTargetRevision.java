package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyRouting;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyNotAllowedException;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Function;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Aísla la revisión pública de key del algoritmo de ejecución y retries. Es
 * también el único control de la key personal de un docente: toda llamada
 * pasa por acá antes de salir al proveedor (decisión del 2026-10-21). */
@Component
public final class GatewayTargetRevision {
  /** Catálogo público; null únicamente en constructores históricos. */
  private final ProviderCredentialPort credentials;
  /** Activaciones de la key personal; sin ellas no sale ninguna. */
  private final PersonalKeyRouting personalKeys;

  /** @param credentialsParam catálogo, sin acceso a secretos */
  public GatewayTargetRevision(ProviderCredentialPort credentialsParam) {
    this(credentialsParam, Optional.empty());
  }

  /** @param credentialsParam catálogo, sin acceso a secretos
   * @param personalKeysParam activaciones de la key personal */
  @Autowired
  public GatewayTargetRevision(ProviderCredentialPort credentialsParam,
      Optional<PersonalKeyRouting> personalKeysParam) {
    credentials = credentialsParam;
    personalKeys = personalKeysParam.orElse(null);
  }

  /** Sin el control de key personal: solo para leer el estado de su breaker.
   * @param target destino de una llamada
   * @return el destino con la revisión que le suma la llamada real */
  public GatewayExecutor.Target withRevision(GatewayExecutor.Target target) {
    if (credentials == null || target.credentialId() == null || target.revision() != null) {
      return target;
    }
    String revision = credentials.get(target.credentialId()).map(CredentialRevision::of).orElse(null);
    return new GatewayExecutor.Target(target.function(), target.provider(), target.model(),
        target.credentialId(), revision);
  }

  /** @param <T> resultado
   * @param spec destino de esta ejecución
   * @return snapshot de revisión para el breaker
   * @throws PersonalKeyNotAllowedException si la key es personal y no está
   *     activada para esta llamada */
  public <T> GatewayExecutor.Spec<T> resolve(GatewayExecutor.Spec<T> spec) {
    return prepare(spec).spec();
  }

  /** @param <T> resultado
   * @param spec destino de esta ejecución
   * @param body ejecución con el destino resuelto
   * @return lo que devuelve la ejecución; con key personal, fuera de los
   *     topes y del cobro de la plataforma ({@link PersonalKeyCall}) */
  public <T> T dispatch(GatewayExecutor.Spec<T> spec, Function<GatewayExecutor.Spec<T>, T> body) {
    var prepared = prepare(spec);
    return prepared.personal() ? PersonalKeyCall.with(() -> body.apply(prepared.spec()))
        : body.apply(prepared.spec());
  }

  private <T> Prepared<T> prepare(GatewayExecutor.Spec<T> spec) {
    if (credentials == null || spec.credentialId() == null) {
      return new Prepared<>(spec, false);
    }
    var credential = credentials.get(spec.credentialId());
    var owner = credential.map(ProviderCredentialPort.Credential::ownerUserId).orElse(null);
    boolean personal = owner != null;
    if (personal && (personalKeys == null
        || !personalKeys.admits(spec.attribution(), spec.function(), spec.credentialId(), owner))) {
      throw new PersonalKeyNotAllowedException(spec.function());
    }
    if (spec.target().revision() != null) {
      return new Prepared<>(spec, personal);
    }
    String revision = credential.map(CredentialRevision::of).orElse(null);
    var target = new GatewayExecutor.Target(spec.function(), spec.provider(), spec.model(),
        spec.credentialId(), revision);
    return new Prepared<>(new GatewayExecutor.Spec<>(target, spec.execution(), spec.failure(),
        spec.attribution()), personal);
  }

  /** Una función con breaker propio suma su nombre a la clave.
   * @param target destino y revisión capturados
   * @return identidad técnica del breaker, sin secretos */
  static String breakerKey(GatewayExecutor.Target target) {
    String normalized = target.provider() == null ? "" : target.provider().toLowerCase(Locale.ROOT);
    String key = target.credentialId() == null ? normalized : normalized + ":" + target.credentialId()
        + (target.revision() == null ? "" : ":" + target.revision());
    return target.function() != null && target.function().ownBreaker()
        ? key + "|" + target.function().name().toLowerCase(Locale.ROOT) : key;
  }

  /** @param <T> resultado
   * @param spec destino resuelto
   * @param personal si sale con la key personal de un docente */
  private record Prepared<T>(GatewayExecutor.Spec<T> spec, boolean personal) { }
}
