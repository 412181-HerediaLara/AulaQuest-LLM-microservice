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
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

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

  /** @param dependencies puertos y servicios que usa el caso de uso */
  public StudentAssistantKeyService(Dependencies dependencies) {
    this.catalog = dependencies.catalog();
    this.keys = dependencies.keys();
    this.credentials = dependencies.credentials();
    this.credentialAdmin = dependencies.credentialAdmin();
    this.connection = dependencies.connection();
    this.secrets = dependencies.secrets();
    this.registry = dependencies.registry();
    this.organizations = dependencies.organizations();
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
    requireConsent(request);
    String apiKey = requireKey(request.apiKey());
    probe(provider, apiKey);
    Optional<StoredKey> existing = keys.find(organization, student, provider.id());
    if (existing.isPresent()) {
      rotate(student, organization, existing.get(), provider, request, apiKey);
    } else {
      create(student, organization, provider, request, apiKey);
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
   * @param providerId proveedor
   * @param apiKey key a probar
   * @return latencia del proveedor en milisegundos */
  public long testNew(String providerId, String apiKey) {
    organizations.requireOrganizationId();
    return probe(catalog.require(providerId), requireKey(apiKey));
  }

  /** Prueba la key guardada. Si sirve queda activa y sin falla; si no, queda
   * marcada como fallida con la razón.
   * @param student alumno dueño
   * @param providerId proveedor
   * @return latencia del proveedor en milisegundos */
  public long testStored(UUID student, String providerId) {
    UUID organization = organizations.requireOrganizationId();
    StudentKeyProvider provider = catalog.require(providerId);
    StoredKey stored = keys.find(organization, student, provider.id()).orElseThrow(this::notFound);
    Credential credential = credentials.get(stored.credentialId()).orElseThrow(this::notFound);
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

  private long probe(StudentKeyProvider provider, String apiKey) {
    try {
      return connection.testConnection(provider.providerKey(), provider.configuration(),
          provider.secrets(apiKey)).latencyMs();
    } catch (ProviderException failure) {
      throw StudentKeyException.rejected(StudentKeyFailure.of(failure));
    }
  }

  private void create(UUID student, UUID organization, StudentKeyProvider provider, SaveCommand request,
      String apiKey) {
    UUID credentialId = UUID.randomUUID();
    Map<String, String> material = provider.secrets(apiKey);
    SecretHandle handle = secrets.store(new SecretSlot(credentialId, null, student, organization, null), material);
    var credential = new NewCredential(credentialId, provider.providerKey(), NAME_PREFIX + provider.label(),
        provider.configuration(), handle, maskOf(provider, material));
    try {
      keys.insert(new NewKey(UUID.randomUUID(), organization, student, provider.id(), credential,
          request.consentVersion(), clock.instant()));
    } catch (RuntimeException failure) {
      destroyQuietly(handle);
      throw failure;
    }
  }

  private void rotate(UUID student, UUID organization, StoredKey stored, StudentKeyProvider provider,
      SaveCommand request, String apiKey) {
    Credential credential = credentials.get(stored.credentialId()).orElseThrow(this::notFound);
    Map<String, String> material = provider.secrets(apiKey);
    SecretHandle handle = secrets.store(
        new SecretSlot(credential.id(), null, student, organization, credential.secretHandle()), material);
    credentialAdmin.rotate(credential.id(), handle, maskOf(provider, material), student);
    keys.markRotated(stored.id(), request.consentVersion(), clock.instant());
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
      OrganizationScopeContext organizations, Clock clock) { }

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
