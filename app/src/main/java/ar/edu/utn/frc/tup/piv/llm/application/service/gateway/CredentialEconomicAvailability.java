package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CredentialEconomicAvailabilityPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CredentialEconomicAvailabilityPort.Key;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.Credential;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Suspensión opt-in por revisión: no deriva saldo de fondos declarados. */
@Component
public final class CredentialEconomicAvailability {
  /** OFF preserva el recorrido previo sin consultas adicionales. */
  private final boolean enabled;
  /** Estado compartido entre réplicas. */
  private final CredentialEconomicAvailabilityPort store;
  /** Revisión actual, sin secretos en claro. */
  private final ProviderCredentialPort credentials;
  /** Permiso acotado al test administrativo explícito en el mismo hilo. */
  private final ThreadLocal<Key> probe = new ThreadLocal<>();

  /** @param enabledParam activación explícita
   * @param storeParam persistencia
   * @param credentialsParam revisiones */
  public CredentialEconomicAvailability(
      @Value("${llm.gateway.economy.credential-availability-enabled:false}") boolean enabledParam,
      CredentialEconomicAvailabilityPort storeParam, ProviderCredentialPort credentialsParam) {
    enabled = enabledParam;
    store = storeParam;
    credentials = credentialsParam;
  }

  /** @param <T> respuesta
   * @param credential revisión efectiva
   * @param call frontera física, no descubrimiento de modelos
   * @return respuesta sin reintentos ni reapertura automática */
  public <T> T execute(Credential credential, Supplier<T> call) {
    if (!enabled) {
      return call.get();
    }
    Key key = key(credential);
    requireCurrent(credential, key);
    if (!key.equals(probe.get()) && store.suspension(key).isPresent()) {
      throw suspended("Credencial sin disponibilidad económica");
    }
    try {
      return call.get();
    } catch (ProviderException failure) {
      if (failure.metadata().economicExhausted()) {
        store.suspend(key);
        throw new ProviderException(failure.code(), "El proveedor agotó su cuota económica", failure,
            new ProviderFailure(ProviderFailureCategory.CAPACITY_LIMITED, failure.metadata().httpStatus(), true));
      }
      throw failure;
    }
  }

  /** Solo se llama desde la prueba de inferencia administrativa ya autorizada.
   * @param <T> respuesta
   * @param credential revisión solicitada
   * @param actor administrador autenticado
   * @param inference inferencia real, nunca listado ni resultado cacheado
   * @return resultado; la auditoría forma parte de la reapertura */
  public <T> T administrativeProbe(Credential credential, CallerIdentity actor, Supplier<T> inference) {
    if (!enabled) {
      return inference.get();
    }
    if (actor == null) {
      throw new IllegalArgumentException("La prueba económica requiere actor autenticado");
    }
    Key key = key(credential);
    requireCurrent(credential, key);
    UUID suspension = store.suspension(key).orElse(null);
    var before = probe.get();
    probe.set(key);
    try {
      T result = inference.get();
      requireCurrent(credential, key);
      if (suspension != null && !store.reopen(key, suspension, actor)) {
        throw suspended("La suspensión cambió durante la prueba; la credencial sigue suspendida");
      }
      return result;
    } finally {
      if (before == null) {
        probe.remove();
      } else {
        probe.set(before);
      }
    }
  }

  /** @param credentialId credencial de un candidato configurado
   * @return disponibilidad observada; la frontera física vuelve a comprobarla */
  public boolean permits(UUID credentialId) {
    return !enabled || credentials.get(credentialId).filter(value -> "ACTIVE".equals(value.status().state()))
        .filter(value -> store.suspension(key(value)).isEmpty()).isPresent();
  }

  private void requireCurrent(Credential credential, Key expected) {
    var current = credentials.get(credential.id());
    if (current.isEmpty() || !"ACTIVE".equals(current.get().status().state()) || !expected.equals(key(current.get()))) {
      throw new ProviderException("CREDENTIAL_REVISION_CHANGED", "La revisión de credencial ya no está activa", null,
          ProviderFailure.of(ProviderFailureCategory.INVALID_CONFIGURATION));
    }
  }

  private static ProviderException suspended(String message) {
    return new ProviderException("CREDENTIAL_ECONOMICALLY_SUSPENDED", message, null,
        ProviderFailure.of(ProviderFailureCategory.CAPACITY_LIMITED));
  }

  private static Key key(Credential credential) {
    return new Key(credential.id(), CredentialRevision.of(credential));
  }
}
