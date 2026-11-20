package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CredentialConflictException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.CredentialScope;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCatalogPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialAdminPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.Credential;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.StoredCredential;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.SecretSlot;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.CredentialField;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderDescriptor;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** Alta y mantenimiento de credenciales de proveedor: la API key va al Vault y
 * en la base queda solo la referencia y la máscara (ADR-027). */
@Service
public class ProviderCredentialService {
  /** Registro de compensaciones fallidas, sin datos del secreto. */
  private static final Logger LOG = LoggerFactory.getLogger(ProviderCredentialService.class);

  /** Largo hasta el que la máscara no muestra ningún carácter. */
  private static final int SHORT_SECRET = 8;

  /** Caracteres visibles al principio y al final de la máscara. */
  private static final int VISIBLE = 4;

  /** Credenciales y modelos por proveedor. */
  private final ProviderCredentialPort repository;

  /** Unicidad de nombre y URL por alcance. */
  private final ProviderCredentialAdminPort admin;

  /** Dónde se guardan las API keys. */
  private final ProviderSecretStorePort secrets;

  /** Protocolos instalados. */
  private final ProviderCatalogPort registry;

  /** Auditoría del alta, en la transacción de la fila. */
  private final ProviderAdminAuditTrail trail;

  /** @param repositoryParam credenciales y modelos
   * @param adminParam unicidad de nombre y URL
   * @param secretsParam almacén de API keys
   * @param registryParam protocolos instalados
   * @param trailParam auditoría del alta */
  public ProviderCredentialService(
      ProviderCredentialPort repositoryParam, ProviderCredentialAdminPort adminParam,
      ProviderSecretStorePort secretsParam, ProviderCatalogPort registryParam, ProviderAdminAuditTrail trailParam) {
    this.repository = repositoryParam;
    this.admin = adminParam;
    this.secrets = secretsParam;
    this.registry = registryParam;
    this.trail = trailParam;
  }

  /** @return la auditoría del alta, que comparten edición, rotación y baja */
  ProviderAdminAuditTrail auditTrail() {
    return trail;
  }

  // La fila y su auditoría van en una transacción; la key del Vault se escribe
  // antes y afuera. Si la fila o la auditoría fallan, se borra la key.
  /** Valida con el adapter, prueba la key con el proveedor, guarda la key y
   * después la fila; si la fila falla, borra la key ya escrita (compensación).
   * @param command datos de la credencial y sus secretos
   * @param actor quien la crea
   * @return la credencial creada, sin secretos en claro */
  public Credential create(NewCredentialCommand command, CallerIdentity actor) {
    var adapter = registry.required(command.providerKey());
    ProviderDescriptor descriptor = adapter.descriptor();
    var material = new ProviderCredentialMaterial(descriptor.key(), command.configuration(), command.secrets());
    adapter.validate(material);
    ensureUnique(command.scope(), command.displayName(), null);
    // HU 10087: como al rotar, la key se prueba antes de guardarla. Si el
    // proveedor la rechaza (422) o no responde (503), no se guarda nada.
    adapter.discoverModels(material);
    UUID id = UUID.randomUUID();
    var handle = secrets.store(
        new SecretSlot(id, command.courseCohortId(), command.ownerUserId(),
            repository.organizationForNewSecret().orElse(null), null), command.secrets());
    var stored = new StoredCredential(
        new CredentialIdentity(id, descriptor.key(), command.displayName().trim()),
        command.courseCohortId(), command.configuration(), handle, mask(descriptor, command.secrets()),
        command.ownerUserId());
    try {
      return trail.created(() -> repository.create(stored, actor.delegatedUserId()), actor);
    } catch (RuntimeException failure) {
      try {
        secrets.destroy(handle);
      } catch (RuntimeException compensation) {
        LOG.warn("No se pudo borrar la key de la credencial {} tras fallar el alta", id, compensation);
      }
      throw failure;
    }
  }

  /** Nombre ya usado en el alcance: CredentialConflictException. La URL puede
   * repetirse: dos cuentas de Groq comparten dirección y se distinguen por el
   * nombre ("Groq A" y "Groq B"), para repartir funciones o usar una de respaldo.
   * @param course curso del alcance, o {@code null} si es global
   * @param name nombre pedido
   * @param excludeId credencial que se edita, o {@code null} en un alta */
  void ensureUnique(UUID course, String name, UUID excludeId) {
    ensureUnique(CredentialScope.course(course), name, excludeId);
  }

  /** Igual, en cualquier alcance: las keys de un docente solo chocan con las suyas.
   * @param scope alcance de la credencial
   * @param name nombre pedido
   * @param excludeId credencial que se edita, o {@code null} en un alta */
  void ensureUnique(CredentialScope scope, String name, UUID excludeId) {
    boolean taken = scope.ownerUserId() == null
        ? admin.nameTaken(scope.courseCohortId(), name, excludeId)
        : admin.ownerNameTaken(scope.ownerUserId(), name, excludeId);
    if (taken) {
      throw new CredentialConflictException("display_name", "Ya hay un proveedor con ese nombre.");
    }
  }

  /** Muestra los 4 primeros y 4 últimos caracteres del primer campo secreto,
   * como {@code gsk_••••a91F}; una key corta no muestra nada.
   * @param descriptor protocolo, para saber qué campos son secretos
   * @param values secretos cargados
   * @return la máscara, o {@code "No necesita clave"} si no hay secretos */
  public static String mask(ProviderDescriptor descriptor, Map<String, String> values) {
    return descriptor.credentialFields().stream()
        .filter(CredentialField::secret)
        .map(field -> values.get(field.key()))
        .filter(value -> value != null && !value.isBlank())
        .findFirst()
        .map(String::trim)
        .map(value -> value.length() <= SHORT_SECRET
            ? "••••••••"
            : value.substring(0, VISIBLE) + "••••" + value.substring(value.length() - VISIBLE))
        .orElse("No necesita clave");
  }

  /** @param providerKey protocolo instalado
   * @param displayName nombre visible
   * @param configuration configuración pública (por ejemplo {@code baseUrl})
   * @param secrets secretos del adapter (por ejemplo {@code apiKey})
   * @param courseCohortId curso dueño, o {@code null} si es global
   * @param ownerUserId docente dueño ("Mis keys"), o {@code null} */
  public record NewCredentialCommand(
      String providerKey, String displayName, Map<String, String> configuration, Map<String, String> secrets,
      UUID courseCohortId, UUID ownerUserId) {
    /** Global o de un curso.
     * @param providerKeyParam protocolo instalado
     * @param displayNameParam nombre visible
     * @param configurationParam configuración pública
     * @param secretsParam secretos del adapter
     * @param courseCohortIdParam curso dueño, o {@code null} si es global */
    public NewCredentialCommand(String providerKeyParam, String displayNameParam,
        Map<String, String> configurationParam, Map<String, String> secretsParam, UUID courseCohortIdParam) {
      this(providerKeyParam, displayNameParam, configurationParam, secretsParam, courseCohortIdParam, null);
    }

    /** @return el alcance de la credencial nueva */
    public CredentialScope scope() {
      return new CredentialScope(courseCohortId, ownerUserId);
    }
  }
}
