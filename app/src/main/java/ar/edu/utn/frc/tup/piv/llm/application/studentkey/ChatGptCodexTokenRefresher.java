package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ChatGptCodexAuthPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ChatGptCodexAuthPort.Tokens;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CredentialRefreshLockPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialAdminPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.Credential;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.SecretHandle;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.SecretSlot;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort.StoredKey;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import java.time.Clock;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Mantiene vigente el token de una cuenta de ChatGPT conectada: lo refresca
 * antes de la invocación cuando está por vencer, o después de un 401, rotando el
 * secreto del Vault una sola vez aunque dos hilos lo intenten a la vez. */
@Service
public class ChatGptCodexTokenRefresher {
  /** Registro de fallas al persistir la rotación, sin datos de la cuenta. */
  private static final Logger LOG = LoggerFactory.getLogger(ChatGptCodexTokenRefresher.class);
  /** Proveedor de la cuenta de ChatGPT. */
  public static final String PROVIDER_KEY = StudentKeyCatalog.CHATGPT_CODEX;
  /** Secreto con el token de acceso. */
  static final String ACCESS_TOKEN = "accessToken";
  /** Secreto con el token de refresco. */
  static final String REFRESH_TOKEN = "refreshToken";
  /** Secreto con el identificador de la cuenta. */
  static final String ACCOUNT_ID = "accountId";
  /** Secreto con el vencimiento del token, en milisegundos. */
  static final String EXPIRES_AT = "expiresAt";
  /** Prefijo de la máscara de la cuenta. */
  static final String MASK_PREFIX = "ChatGPT";
  /** Separador entre el nombre del producto y el plan en la máscara. */
  private static final String MASK_PLAN_SEPARATOR = " · ";
  /** Milisegundos por segundo. */
  private static final long MILLIS_PER_SECOND = 1000L;
  /** Código de token rechazado. */
  private static final int HTTP_UNAUTHORIZED = 401;
  /** Intentos totales para persistir la rotación en la base. */
  private static final int PERSIST_ATTEMPTS = 3;

  /** Credenciales del alumno. */
  private final ProviderCredentialPort credentials;
  /** Rotación de la credencial. */
  private final ProviderCredentialAdminPort credentialAdmin;
  /** Secretos en el Vault. */
  private final ProviderSecretStorePort secrets;
  /** Fila de la key del alumno. */
  private final StudentAssistantKeyPort keys;
  /** Intercambio con el servicio de autorización. */
  private final ChatGptCodexAuthPort auth;
  /** Bloqueo por credencial. */
  private final CredentialRefreshLockPort lock;
  /** Bloqueos en memoria que serializan el refresco de cada credencial. */
  private final Map<UUID, ReentrantLock> localLocks = new ConcurrentHashMap<>();
  /** Transacción corta con el bloqueo y la rotación. */
  private final TransactionTemplate transactions;
  /** Reloj del servicio. */
  private final Clock clock;
  /** Margen con el que se refresca antes del vencimiento. */
  private final Duration refreshSkew;

  /** @param ports puertos del refresco
   * @param transactionManager administrador de transacciones
   * @param clockParam reloj del servicio
   * @param refreshSkewParam margen antes del vencimiento */
  public ChatGptCodexTokenRefresher(Ports ports, PlatformTransactionManager transactionManager, Clock clockParam,
      @Value("${llm.chatgpt-codex.refresh-skew:PT10M}") Duration refreshSkewParam) {
    this.credentials = ports.credentials();
    this.credentialAdmin = ports.credentialAdmin();
    this.secrets = ports.secrets();
    this.keys = ports.keys();
    this.auth = ports.auth();
    this.lock = ports.lock();
    this.transactions = new TransactionTemplate(transactionManager);
    this.clock = clockParam;
    this.refreshSkew = refreshSkewParam;
  }

  /** @param credential credencial que se va a invocar
   * @return si es la cuenta de ChatGPT de un alumno */
  public boolean supports(Credential credential) {
    return credential != null && PROVIDER_KEY.equals(credential.providerKey())
        && ProviderCredentialPort.STUDENT_SCOPE.equals(credential.scopeName());
  }

  /** Devuelve los secretos vigentes y, si están por vencer, los refresca.
   * @param credential credencial a usar
   * @return los secretos listos para invocar */
  public Map<String, String> refreshIfNeeded(Credential credential) {
    return ensureFresh(credential, false);
  }

  /** Refresca después de que el adaptador rechazó el token, salvo que otro
   * hilo ya lo haya hecho.
   * @param credential credencial a usar
   * @return los secretos listos para reintentar */
  public Map<String, String> refreshAfterUnauthorized(Credential credential) {
    return ensureFresh(credential, true);
  }

  private Map<String, String> ensureFresh(Credential credential, boolean forced) {
    Map<String, String> current = secrets.resolve(credential.secretHandle());
    if (!forced && !expiring(current)) {
      return current;
    }
    ReentrantLock local = localLock(credential.id());
    local.lock();
    try {
      return refreshSerially(credential, current, forced);
    } finally {
      local.unlock();
    }
  }

  private ReentrantLock localLock(UUID credentialId) {
    return localLocks.computeIfAbsent(credentialId, ignored -> new ReentrantLock());
  }

  private Map<String, String> refreshSerially(Credential credential, Map<String, String> before, boolean forced) {
    RefreshPlan plan = planRefresh(credential, before, forced);
    if (plan.refreshToken() == null) {
      return plan.secrets();
    }
    Tokens tokens;
    try {
      tokens = auth.refresh(plan.refreshToken());
    } catch (ProviderException failure) {
      Optional<Map<String, String>> latest = latestIfRotated(plan);
      if (latest.isPresent()) {
        return latest.get();
      }
      throw failure;
    }
    Map<String, String> updated = rotatedMaterial(plan.secrets(), tokens);
    SecretHandle rotated = secrets.store(new SecretSlot(plan.credential().id(),
        plan.credential().courseCohortId(), plan.credential().ownerUserId(),
        plan.credential().organizationId(), plan.credential().secretHandle()), updated);
    persist(plan.credential(), rotated, mask(tokens.planType()));
    return updated;
  }

  private RefreshPlan planRefresh(Credential credential, Map<String, String> before, boolean forced) {
    RefreshPlan plan = transactions.execute(status -> {
      lock.lockCredential(credential.id());
      Credential fresh = credentials.get(credential.id()).orElse(credential);
      Map<String, String> latest = secrets.resolve(fresh.secretHandle());
      boolean otherThreadWon = !Objects.equals(latest.get(ACCESS_TOKEN), before.get(ACCESS_TOKEN));
      if (otherThreadWon || (!forced && !expiring(latest))) {
        return new RefreshPlan(fresh, latest, null);
      }
      String refreshToken = latest.get(REFRESH_TOKEN);
      if (refreshToken == null || refreshToken.isBlank()) {
        throw rejected("La cuenta de ChatGPT no tiene un token de refresco");
      }
      return new RefreshPlan(fresh, latest, refreshToken);
    });
    return plan == null ? new RefreshPlan(credential, before, null) : plan;
  }

  private Optional<Map<String, String>> latestIfRotated(RefreshPlan plan) {
    Credential fresh = credentials.get(plan.credential().id()).orElse(plan.credential());
    Map<String, String> latest = secrets.resolve(fresh.secretHandle());
    boolean rotated = !Objects.equals(latest.get(ACCESS_TOKEN), plan.secrets().get(ACCESS_TOKEN));
    return rotated ? Optional.of(latest) : Optional.empty();
  }

  private Map<String, String> rotatedMaterial(Map<String, String> current, Tokens tokens) {
    Map<String, String> updated = new LinkedHashMap<>(current);
    updated.put(ACCESS_TOKEN, tokens.accessToken());
    updated.put(REFRESH_TOKEN, tokens.refreshToken());
    if (tokens.accountId() != null && !tokens.accountId().isBlank()) {
      updated.put(ACCOUNT_ID, tokens.accountId());
    }
    updated.put(EXPIRES_AT, String.valueOf(clock.millis()
        + Math.max(0L, tokens.expiresInSeconds()) * MILLIS_PER_SECOND));
    return updated;
  }

  private void persist(Credential credential, SecretHandle rotated, String mask) {
    for (int attempt = 0; attempt < PERSIST_ATTEMPTS; attempt++) {
      if (persistOnce(credential, rotated, mask)) {
        return;
      }
    }
    LOG.error("No se pudo registrar la rotación del token de la credencial {}", credential.id());
    throw rejected("La cuenta de ChatGPT debe reconectarse");
  }

  private boolean persistOnce(Credential credential, SecretHandle rotated, String mask) {
    try {
      transactions.executeWithoutResult(status -> {
        lock.lockCredential(credential.id());
        credentialAdmin.rotate(credential.id(), rotated, mask, credential.ownerUserId());
        bumpSecretVersion(credential);
      });
      return true;
    } catch (RuntimeException failure) {
      return false;
    }
  }

  private void bumpSecretVersion(Credential credential) {
    UUID organization = credential.organizationId();
    UUID owner = credential.ownerUserId();
    if (organization == null || owner == null) {
      return;
    }
    Optional<StoredKey> stored = keys.find(organization, owner, PROVIDER_KEY);
    stored.ifPresent(key -> keys.markRotated(key.id(), key.consentVersion(), clock.instant()));
  }

  private boolean expiring(Map<String, String> material) {
    try {
      long expiresAt = Long.parseLong(material.getOrDefault(EXPIRES_AT, "0"));
      return expiresAt - clock.millis() < refreshSkew.toMillis();
    } catch (NumberFormatException invalid) {
      return true;
    }
  }

  private static String mask(String planType) {
    return planType == null || planType.isBlank() ? MASK_PREFIX : MASK_PREFIX + MASK_PLAN_SEPARATOR + planType;
  }

  private static ProviderException rejected(String detail) {
    return new ProviderException("CHATGPT_CODEX_REFRESH_REJECTED", detail, null,
        ProviderFailure.of(ProviderFailureCategory.ACCESS_DENIED));
  }

  /** @param failure fallo del proveedor
   * @return si fue un token rechazado */
  public static boolean unauthorized(ProviderException failure) {
    Integer status = failure.metadata().httpStatus();
    return status != null && status == HTTP_UNAUTHORIZED;
  }

  // Decisión corta de la transacción: credencial, secretos leídos y token de
  // refresco a usar, o {@code null} si no hace falta refrescar.
  private record RefreshPlan(Credential credential, Map<String, String> secrets, String refreshToken) { }

  // Puertos que usa el refresco: credenciales, rotación, Vault, fila de la
  // key, servicio de autorización y bloqueo por credencial.
  @org.springframework.stereotype.Component
  public record Ports(ProviderCredentialPort credentials, ProviderCredentialAdminPort credentialAdmin,
      ProviderSecretStorePort secrets, StudentAssistantKeyPort keys, ChatGptCodexAuthPort auth,
      CredentialRefreshLockPort lock) { }
}
