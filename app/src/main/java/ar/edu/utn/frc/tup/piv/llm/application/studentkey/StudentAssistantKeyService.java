package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCatalogPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialAdminPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.Credential;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.SecretHandle;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.SecretSlot;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.VaultSecret;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort.NewCredential;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort.NewKey;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort.StoredKey;
import ar.edu.utn.frc.tup.piv.llm.application.service.ProviderCredentialAdminService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ProviderCredentialService;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** La key propia del alumno para el asistente del IDE: alta (probada antes de
 * guardarla), rotación, baja y prueba de conexión. La key va al Vault, en la
 * base queda la máscara, y nunca se devuelve ni se registra. La organización
 * sale siempre del contexto del pedido. */
@Service
public class StudentAssistantKeyService {
  /** Registro de compensaciones fallidas, sin datos de la key. */
  private static final Logger LOG = LoggerFactory.getLogger(StudentAssistantKeyService.class);
  /** Prefijo del nombre de la credencial del alumno. */
  private static final String NAME_PREFIX = "Asistente · ";
  /** Campo del cuerpo con la key. */
  private static final String API_KEY_FIELD = "api_key";
  /** Campo del cuerpo con el orden de las keys. */
  private static final String PROVIDERS_FIELD = "providers";
  /** Código de campo: la key no empieza con el prefijo del proveedor. */
  public static final String KEY_FORMAT = "STUDENT_KEY_FORMAT";
  /** Código de campo: la key tiene un largo fuera de rango o espacios. */
  public static final String KEY_LENGTH = "STUDENT_KEY_LENGTH";

  /** Proveedores admitidos y consentimiento vigente. */
  private final StudentKeyCatalog catalog;
  /** Keys de los alumnos. */
  private final StudentAssistantKeyPort keys;
  /** Credenciales de proveedor. */
  private final ProviderCredentialPort credentials;
  /** Escritura de la rotación. */
  private final ProviderCredentialAdminPort credentialAdmin;
  /** Prueba de conexión con el proveedor, la misma de "Mis keys". */
  private final ProviderCredentialAdminService connection;
  /** Dónde se guardan las API keys. */
  private final ProviderSecretStorePort secrets;
  /** Protocolos instalados, para la máscara. */
  private final ProviderCatalogPort registry;
  /** Organización del pedido. */
  private final OrganizationScopeContext organizations;
  /** Reloj del servicio. */
  private final Clock clock;
  /** Pruebas de conexión permitidas por alumno y hora. */
  private final int connectionTestsPerHour;
  /** Transacción para mantener sincronizadas credencial y versión de la key. */
  private final TransactionTemplate transactions;
  /** Refresco del token de la cuenta de ChatGPT. */
  private final ChatGptCodexTokenRefresher tokenRefresher;
  /** Altas permitidas por alumno y hora. */
  private final int savesPerHour;

  /** @param dependencies puertos y servicios que usa el caso de uso
   * @param transactionManager administrador de transacciones
   * @param connectionTestsParam pruebas de conexión por alumno y hora
   * @param savesParam altas por alumno y hora */
  public StudentAssistantKeyService(Dependencies dependencies, PlatformTransactionManager transactionManager,
      @Value("${llm.student-keys.limits.connection-tests-per-hour:10}") int connectionTestsParam,
      @Value("${llm.student-keys.limits.saves-per-hour:5}") int savesParam) {
    this.transactions = new TransactionTemplate(transactionManager);
    this.connectionTestsPerHour = connectionTestsParam;
    this.savesPerHour = savesParam;
    this.catalog = dependencies.catalog();
    this.keys = dependencies.keys();
    this.credentials = dependencies.credentials();
    this.credentialAdmin = dependencies.credentialAdmin();
    this.connection = dependencies.connection();
    this.secrets = dependencies.secrets();
    this.registry = dependencies.registry();
    this.organizations = dependencies.organizations();
    this.tokenRefresher = dependencies.tokenRefresher();
    this.clock = dependencies.clock();
  }

  /** @param student alumno que consulta
   * @return proveedores admitidos, consentimiento vigente y sus keys (solo máscara) */
  public Overview overview(UUID student) {
    UUID organization = organizations.requireOrganizationId();
    List<String> admitted = catalog.admittedIds();
    List<StoredKey> own = keys.list(organization, student).stream()
        .filter(key -> admitted.contains(key.provider())).toList();
    return new Overview(catalog.admitted(), catalog.consentVersion(), own);
  }

  /** Prueba la key y, si el proveedor la acepta, la guarda o la rota. Si la
   * rechaza no se guarda nada.
   * @param student alumno dueño
   * @param request proveedor, key y consentimiento
   * @return la key guardada, con su máscara */
  public StoredKey save(UUID student, SaveCommand request) {
    UUID organization = organizations.requireOrganizationId();
    StudentKeyProvider provider = catalog.require(request.provider());
    rejectApiKeyProvider(provider);
    requireConsent(request);
    String apiKey = requireKey(request.apiKey());
    requireFormat(provider, apiKey);
    consume(organization, student, StudentAssistantKeyPort.ACTION_SAVE, savesPerHour);
    probe(provider, apiKey);
    Optional<StoredKey> existing = keys.find(organization, student, provider.id());
    if (existing.isPresent()) {
      rotate(student, organization, existing.get(), request.consentVersion(), provider.secrets(apiKey),
          maskOf(provider, provider.secrets(apiKey)));
    } else {
      create(student, organization, provider, request.consentVersion(), provider.secrets(apiKey),
          maskOf(provider, provider.secrets(apiKey)));
    }
    return keys.find(organization, student, provider.id()).orElseThrow();
  }

  /** Guarda la key de una cuenta conectada por login, creándola o rotándola
   * por el mismo camino que {@link #save}.
   * @param student alumno dueño
   * @param request proveedor, secretos, máscara y consentimiento
   * @return la key guardada, con su máscara */
  public StoredKey saveConnected(UUID student, ConnectedKey request) {
    UUID organization = organizations.requireOrganizationId();
    StudentKeyProvider provider = catalog.require(request.provider());
    if (!StudentKeyCatalog.CHATGPT_CODEX.equals(provider.id())) {
      throw CatalogCodes.unprocessable("Ese proveedor no se conecta con una cuenta de ChatGPT.", "provider",
          CatalogCodes.VALIDATION_INVALID_VALUE, Map.of());
    }
    if (!catalog.consentVersion().equals(request.consentVersion())) {
      throw StudentKeyException.consentRequired();
    }
    consume(organization, student, StudentAssistantKeyPort.ACTION_SAVE, savesPerHour);
    Optional<StoredKey> existing = keys.find(organization, student, provider.id());
    if (existing.isPresent()) {
      rotate(student, organization, existing.get(), request.consentVersion(), request.secrets(),
          request.mask());
    } else {
      create(student, organization, provider, request.consentVersion(), request.secrets(), request.mask());
    }
    return keys.find(organization, student, provider.id()).orElseThrow();
  }

  /** Borra la key: el secreto del Vault, la credencial y la fila.
   * @param student alumno dueño
   * @param providerId proveedor
   * @throws ResourceNotFoundException si no cargó una key de ese proveedor (404) */
  public void remove(UUID student, String providerId) {
    UUID organization = organizations.requireOrganizationId();
    StudentKeyProvider provider = catalog.require(providerId);
    StoredKey stored = keys.find(organization, student, provider.id()).orElseThrow(this::notFound);
    Optional<Credential> credential = credentials.get(stored.credentialId());
    keys.delete(stored.id());
    credential.map(Credential::secretHandle).filter(VaultSecret.class::isInstance).ifPresent(this::destroyQuietly);
  }

  /** Prueba una key sin guardarla.
   * @param student alumno que prueba
   * @param providerId proveedor
   * @param apiKey key a probar
   * @return latencia del proveedor en milisegundos */
  public long testNew(UUID student, String providerId, String apiKey) {
    UUID organization = organizations.requireOrganizationId();
    StudentKeyProvider provider = catalog.require(providerId);
    rejectApiKeyProvider(provider);
    String candidate = requireKey(apiKey);
    requireFormat(provider, candidate);
    consume(organization, student, StudentAssistantKeyPort.ACTION_CONNECTION_TEST, connectionTestsPerHour);
    return probe(provider, candidate);
  }

  /** Prueba la key guardada. Si sirve queda activa y sin falla; si no, queda
   * marcada como fallida con la razón.
   * @param student alumno dueño
   * @param providerId proveedor
   * @return latencia del proveedor en milisegundos
   * @throws ResourceNotFoundException si no cargó una key de ese proveedor (404) */
  public long testStored(UUID student, String providerId) {
    UUID organization = organizations.requireOrganizationId();
    StudentKeyProvider provider = catalog.require(providerId);
    StoredKey stored = keys.find(organization, student, provider.id()).orElseThrow(this::notFound);
    Credential credential = credentials.get(stored.credentialId()).orElseThrow(this::notFound);
    consume(organization, student, StudentAssistantKeyPort.ACTION_CONNECTION_TEST, connectionTestsPerHour);
    if (StudentKeyCatalog.CHATGPT_CODEX.equals(provider.id())) {
      return testConnected(credential);
    }
    try {
      long latency = probe(provider, secrets.resolve(credential.secretHandle()).get(StudentKeyProvider.SECRET_FIELD));
      keys.markActive(stored.credentialId());
      return latency;
    } catch (StudentKeyException rejected) {
      if (!StudentKeyException.CONSENT_REQUIRED.equals(rejected.reason())) {
        keys.markFailing(stored.credentialId(), rejected.reason(), clock.instant());
      }
      throw rejected;
    }
  }

  private long testConnected(Credential credential) {
    try {
      tokenRefresher.refreshIfNeeded(credential);
      keys.markActive(credential.id());
      return 0L;
    } catch (ProviderException failure) {
      StudentKeyException rejected = StudentKeyException.rejected(StudentKeyFailure.of(failure));
      keys.markFailing(credential.id(), rejected.reason(), clock.instant());
      throw rejected;
    }
  }

  /** Define cuál key es la principal y cuál el respaldo.
   * @param student alumno dueño
   * @param providers proveedores de las keys guardadas, del principal al respaldo
   * @return las keys del alumno en el orden nuevo
   * @throws ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException
   *     422 si la lista no coincide con las keys guardadas */
  public Overview reorder(UUID student, List<String> providers) {
    UUID organization = organizations.requireOrganizationId();
    List<String> wanted = normalized(providers);
    List<String> stored = ownKeys(organization, student).stream().map(StoredKey::provider).toList();
    if (wanted.isEmpty() || wanted.size() != new HashSet<>(wanted).size()
        || !new HashSet<>(wanted).equals(new HashSet<>(stored))) {
      throw CatalogCodes.unprocessable("La lista tiene que nombrar exactamente tus keys guardadas, sin repetir.",
          PROVIDERS_FIELD, CatalogCodes.VALIDATION_INVALID_VALUE, Map.of());
    }
    keys.reorder(organization, student, wanted);
    return overview(student);
  }

  private static List<String> normalized(List<String> providers) {
    List<String> out = new ArrayList<>();
    if (providers != null) {
      for (String provider : providers) {
        out.add(provider == null ? "" : provider.trim().toLowerCase(Locale.ROOT));
      }
    }
    return out;
  }

  private List<StoredKey> ownKeys(UUID organization, UUID student) {
    List<String> admitted = catalog.admittedIds();
    return keys.list(organization, student).stream().filter(key -> admitted.contains(key.provider())).toList();
  }

  /** El largo y el prefijo se validan antes de llamar al proveedor; el mensaje
   * no repite la key.
   * @param provider proveedor cuyas reglas de formato se aplican
   * @param apiKey key a validar */
  private static void requireFormat(StudentKeyProvider provider, String apiKey) {
    List<Map<String, Object>> errors = new ArrayList<>();
    if (!apiKey.startsWith(provider.keyPrefix())) {
      errors.add(CatalogCodes.fieldError(API_KEY_FIELD, KEY_FORMAT, Map.of("prefix", provider.keyPrefix())));
    }
    boolean spaces = apiKey.chars().anyMatch(Character::isWhitespace);
    if (spaces || apiKey.length() < provider.minKeyLength() || apiKey.length() > provider.maxKeyLength()) {
      errors.add(CatalogCodes.fieldError(API_KEY_FIELD, KEY_LENGTH,
          Map.of("min", provider.minKeyLength(), "max", provider.maxKeyLength())));
    }
    if (!errors.isEmpty()) {
      throw CatalogCodes.unprocessable("La key no tiene el formato que usa el proveedor.", errors);
    }
  }

  /** Cuenta la acción en la hora en curso o falla con 429 y el tiempo que
   * falta para la próxima hora.
   * @param organization organización del alumno
   * @param student alumno que realiza la acción
   * @param action acción que se cuenta
   * @param limit máximo de acciones por hora */
  private void consume(UUID organization, UUID student, String action, int limit) {
    Instant now = clock.instant();
    Instant window = now.truncatedTo(ChronoUnit.HOURS);
    if (!keys.consumeAction(organization, student, action, window, limit)) {
      long seconds = Duration.between(now, window.plus(1, ChronoUnit.HOURS)).toSeconds();
      throw new StudentKeyRateLimitException(action, Math.max(1, seconds));
    }
  }

  private long probe(StudentKeyProvider provider, String apiKey) {
    try {
      return connection.testConnection(provider.providerKey(), provider.configuration(),
          provider.secrets(apiKey)).latencyMs();
    } catch (ProviderException failure) {
      throw StudentKeyException.rejected(StudentKeyFailure.of(failure));
    }
  }

  private void create(UUID student, UUID organization, StudentKeyProvider provider, String consentVersion,
      Map<String, String> material, String mask) {
    UUID credentialId = UUID.randomUUID();
    SecretHandle handle = secrets.store(new SecretSlot(credentialId, null, student, organization, null), material);
    var credential = new NewCredential(credentialId, provider.providerKey(), NAME_PREFIX + provider.label(),
        provider.configuration(), handle, mask);
    try {
      keys.insert(new NewKey(UUID.randomUUID(), organization, student, provider.id(), credential,
          consentVersion, clock.instant()));
    } catch (RuntimeException failure) {
      destroyQuietly(handle);
      throw failure;
    }
  }

  private void rotate(UUID student, UUID organization, StoredKey stored,
      String consentVersion, Map<String, String> material, String mask) {
    Credential credential = credentials.get(stored.credentialId()).orElseThrow(this::notFound);
    SecretHandle handle = secrets.store(
        new SecretSlot(credential.id(), null, student, organization, credential.secretHandle()), material);
    // Vault conserva la versión anterior; el rollback descarta el secreto local.
    transactions.executeWithoutResult(status -> {
      credentialAdmin.rotate(credential.id(), handle, mask, student);
      keys.markRotated(stored.id(), consentVersion, clock.instant());
    });
  }

  private static void rejectApiKeyProvider(StudentKeyProvider provider) {
    if (StudentKeyCatalog.CHATGPT_CODEX.equals(provider.id())) {
      throw CatalogCodes.unprocessable("La cuenta de ChatGPT se conecta desde el dispositivo, no con una key.",
          "api_key", CatalogCodes.VALIDATION_INVALID_VALUE, Map.of());
    }
  }

  private String maskOf(StudentKeyProvider provider, Map<String, String> material) {
    return ProviderCredentialService.mask(registry.required(provider.providerKey()).descriptor(), material);
  }

  private void requireConsent(SaveCommand request) {
    boolean current = request.consentAccepted() && catalog.consentVersion().equals(request.consentVersion());
    if (!current) {
      throw StudentKeyException.consentRequired();
    }
  }

  private static String requireKey(String apiKey) {
    if (apiKey == null || apiKey.isBlank()) {
      throw CatalogCodes.unprocessable("Falta la key.", "api_key", CatalogCodes.VALIDATION_REQUIRED, Map.of());
    }
    return apiKey;
  }

  private ResourceNotFoundException notFound() {
    return new ResourceNotFoundException("No hay una key cargada para ese proveedor");
  }

  private void destroyQuietly(SecretHandle handle) {
    try {
      secrets.destroy(handle);
    } catch (RuntimeException failure) {
      LOG.warn("No se pudo borrar un secreto de key de alumno ({})", failure.getClass().getSimpleName());
    }
  }

  // Puertos y servicios que usa el caso de uso.
  @org.springframework.stereotype.Component
  public record Dependencies(StudentKeyCatalog catalog, StudentAssistantKeyPort keys,
      ProviderCredentialPort credentials, ProviderCredentialAdminPort credentialAdmin,
      ProviderCredentialAdminService connection, ProviderSecretStorePort secrets, ProviderCatalogPort registry,
      OrganizationScopeContext organizations, ChatGptCodexTokenRefresher tokenRefresher, Clock clock) { }

  /** Key de una cuenta conectada por login: ya trae los secretos y la máscara.
   * @param provider proveedor
   * @param secrets secretos de la credencial
   * @param mask máscara mostrable
   * @param consentVersion versión del consentimiento aceptada */
  public record ConnectedKey(String provider, Map<String, String> secrets, String mask, String consentVersion) {
    /** Copia defensiva de los secretos. */
    public ConnectedKey {
      secrets = Map.copyOf(secrets);
    }

    @Override
    public String toString() {
      return "ConnectedKey[provider=" + provider + ", secrets=***, consentVersion=" + consentVersion + "]";
    }
  }

  /** Pedido de alta o rotación. Su {@code toString} no muestra la key.
   * @param provider proveedor
   * @param apiKey key del alumno
   * @param consentVersion versión del consentimiento aceptada
   * @param consentAccepted si el alumno aceptó */
  public record SaveCommand(String provider, String apiKey, String consentVersion, boolean consentAccepted) {
    @Override
    public String toString() {
      return "SaveCommand[provider=" + provider + ", apiKey=***, consentVersion=" + consentVersion + "]";
    }
  }

  /** @param admitted proveedores admitidos
   * @param consentVersion consentimiento vigente
   * @param keys keys del alumno, solo con la máscara */
  public record Overview(List<StudentKeyProvider> admitted, String consentVersion, List<StoredKey> keys) { }
}
