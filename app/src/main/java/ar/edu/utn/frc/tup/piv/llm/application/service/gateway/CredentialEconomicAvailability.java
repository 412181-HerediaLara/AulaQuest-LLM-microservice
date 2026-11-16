package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CredentialEconomicAvailabilityPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CredentialEconomicAvailabilityPort.Key;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.Credential;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.TeacherNoticePort;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Suspensión por revisión: no deriva saldo de fondos declarados. Es opt-in
 * para las keys de la plataforma y está siempre activa para las personales de
 * un docente, que además se cortan un rato tras fallas seguidas (decisión D5). */
@Component
public final class CredentialEconomicAvailability {
  /** Logger; nunca recibe secretos. */
  private static final Logger LOG = LoggerFactory.getLogger(CredentialEconomicAvailability.class);
  /** Motivo de la suspensión por saldo agotado. */
  private static final String QUOTA = "PROVIDER_ECONOMIC_QUOTA";
  /** Alcance de la key de un alumno. */
  private static final String STUDENT_SCOPE = "STUDENT";
  /** Fallas seguidas que cortan una key personal, si no se configura otra cosa. */
  private static final int DEFAULT_THRESHOLD = 3;
  /** Primera espera de una key personal cortada, en minutos. */
  private static final int DEFAULT_BASE_MINUTES = 10;
  /** Espera máxima, en minutos. */
  private static final int DEFAULT_MAX_MINUTES = 60;
  /** OFF preserva el recorrido previo (salvo las keys personales). */
  private final boolean enabled;
  /** Estado compartido entre réplicas. */
  private final CredentialEconomicAvailabilityPort store;
  /** Revisión actual, sin secretos en claro. */
  private final ProviderCredentialPort credentials;
  /** Cuántas fallas seguidas y cuánta espera cortan una key personal. */
  private final CredentialEconomicAvailabilityPort.FailurePolicy failures;
  /** Avisos al dueño de una key personal que se suspende, o {@code null}. */
  private TeacherNoticePort notices;
  /** Permiso acotado al test administrativo explícito en el mismo hilo. */
  private final ThreadLocal<Key> probe = new ThreadLocal<>();

  /** @param enabledParam activación explícita
   * @param storeParam persistencia
   * @param credentialsParam revisiones */
  public CredentialEconomicAvailability(boolean enabledParam, CredentialEconomicAvailabilityPort storeParam,
      ProviderCredentialPort credentialsParam) {
    this(enabledParam, storeParam, credentialsParam, DEFAULT_THRESHOLD, DEFAULT_BASE_MINUTES, DEFAULT_MAX_MINUTES);
  }

  /** @param enabledParam activación explícita
   * @param storeParam persistencia
   * @param credentialsParam revisiones
   * @param threshold fallas seguidas que cortan una key personal
   * @param baseMinutes primera espera, en minutos
   * @param maxMinutes espera máxima, a la que se llega duplicando */
  @Autowired
  public CredentialEconomicAvailability(
      @Value("${llm.gateway.economy.credential-availability-enabled:false}") boolean enabledParam,
      CredentialEconomicAvailabilityPort storeParam, ProviderCredentialPort credentialsParam,
      @Value("${llm.gateway.personal-keys.failure-threshold:3}") int threshold,
      @Value("${llm.gateway.personal-keys.suspension-minutes:10}") int baseMinutes,
      @Value("${llm.gateway.personal-keys.suspension-max-minutes:60}") int maxMinutes) {
    enabled = enabledParam;
    store = storeParam;
    credentials = credentialsParam;
    failures = new CredentialEconomicAvailabilityPort.FailurePolicy(Math.max(1, threshold),
        Duration.ofMinutes(Math.max(1, baseMinutes)), Duration.ofMinutes(Math.max(baseMinutes, maxMinutes)));
  }

  /** @param noticesParam avisos al dueño de la key cuando se suspende */
  @Autowired(required = false)
  void setNotices(TeacherNoticePort noticesParam) {
    this.notices = noticesParam;
  }

  /** @param <T> respuesta
   * @param credential revisión efectiva
   * @param call frontera física, no descubrimiento de modelos
   * @return respuesta sin reintentos ni reapertura automática */
  public <T> T execute(Credential credential, Supplier<T> call) {
    // La key de un alumno no se suspende: su estado lo lleva la key del alumno.
    if (STUDENT_SCOPE.equals(credential.scopeName())) {
      return call.get();
    }
    boolean personal = personal(credential);
    if (!enabled && !personal) {
      return call.get();
    }
    Key key = key(credential);
    requireCurrent(credential, key);
    if (!key.equals(probe.get()) && store.suspension(key).isPresent()) {
      throw suspended("Credencial sin disponibilidad económica");
    }
    try {
      T result = call.get();
      if (personal) {
        store.recordSuccess(key);
      }
      return result;
    } catch (ProviderException failure) {
      if (failure.metadata().economicExhausted()) {
        store.suspend(key);
        announceSuspension(credential, key);
        throw new ProviderException(failure.code(), "El proveedor agotó su cuota económica", failure,
            new ProviderFailure(ProviderFailureCategory.CAPACITY_LIMITED, failure.metadata().httpStatus(), true));
      }
      if (personal) {
        store.recordFailure(key, failures);
        announceSuspension(credential, key);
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
    boolean personal = personal(credential);
    if (!enabled && !personal) {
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
      if (personal) {
        store.recordSuccess(key);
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
    return !enabled || permitsPersonal(credentialId);
  }

  /** Igual que {@link #permits} pero sin depender del interruptor: la key
   * personal de un docente siempre se cuida.
   * @param credentialId key personal de un candidato
   * @return disponibilidad observada; la frontera física vuelve a comprobarla */
  public boolean permitsPersonal(UUID credentialId) {
    return credentials.get(credentialId).filter(value -> "ACTIVE".equals(value.status().state()))
        .filter(value -> store.suspension(key(value)).isEmpty()).isPresent();
  }

  /** @param credentialId credencial de un candidato
   * @return su suspensión vigente (saldo agotado o fallas seguidas), si la hay */
  public Optional<CredentialEconomicAvailabilityPort.Suspension> suspensionOf(UUID credentialId) {
    return credentials.get(credentialId)
        .filter(value -> enabled || personal(value))
        .flatMap(value -> store.current(key(value)));
  }

  // Si la falla dejó la key suspendida, avisa al dueño (adenda §6.1 y §6.2). Un
  // aviso que falla no cambia el resultado de la llamada.
  private void announceSuspension(Credential credential, Key key) {
    if (notices == null || !personal(credential)) {
      return;
    }
    try {
      store.current(key).ifPresent(suspension -> {
        if (QUOTA.equals(suspension.reason())) {
          notices.keyWithoutBalance(credential.id(), suspension.id());
        } else {
          notices.keySuspended(credential.id(), suspension.id(), suspension.until());
        }
      });
    } catch (RuntimeException failure) {
      LOG.warn("No se pudo avisar la suspensión de la key [tipo={}]", failure.getClass().getSimpleName());
    }
  }

  private static boolean personal(Credential credential) {
    return credential.ownerUserId() != null;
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
