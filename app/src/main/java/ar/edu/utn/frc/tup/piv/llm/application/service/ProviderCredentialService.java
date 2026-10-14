package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.ProviderRegistry;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialAdminRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository.Credential;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository.CredentialIdentity;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository.StoredCredential;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CredentialConflictException;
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
  private final ProviderCredentialRepository repository;

  /** Unicidad de nombre y URL por alcance. */
  private final ProviderCredentialAdminRepository admin;

  /** Dónde se guardan las API keys. */
  private final ProviderSecretStorePort secrets;

  /** Protocolos instalados. */
  private final ProviderRegistry registry;

  /** @param repositoryParam credenciales y modelos
   * @param adminParam unicidad de nombre y URL
   * @param secretsParam almacén de API keys
   * @param registryParam protocolos instalados */
  public ProviderCredentialService(
      ProviderCredentialRepository repositoryParam, ProviderCredentialAdminRepository adminParam,
      ProviderSecretStorePort secretsParam, ProviderRegistry registryParam) {
    this.repository = repositoryParam;
    this.admin = adminParam;
    this.secrets = secretsParam;
    this.registry = registryParam;
  }

  /** Valida con el adapter, guarda la key y después la fila; si la fila falla,
   * borra la key ya escrita (compensación).
   * @param command datos de la credencial y sus secretos
   * @param actor usuario que la crea
   * @return la credencial creada, sin secretos en claro */
  public Credential create(NewCredentialCommand command, UUID actor) {
    var adapter = registry.required(command.providerKey());
    ProviderDescriptor descriptor = adapter.descriptor();
    adapter.validate(new ProviderCredentialMaterial(descriptor.key(), command.configuration(), command.secrets()));
    ensureUnique(command.courseCohortId(), descriptor.key(), command.displayName(), command.configuration(), null);
    UUID id = UUID.randomUUID();
    var handle = secrets.store(new SecretSlot(id, command.courseCohortId()), command.secrets());
    try {
      return repository.create(
          new StoredCredential(
              new CredentialIdentity(id, descriptor.key(), command.displayName().trim()),
              command.courseCohortId(), command.configuration(), handle, mask(descriptor, command.secrets())),
          actor);
    } catch (RuntimeException failure) {
      try {
        secrets.destroy(handle);
      } catch (RuntimeException compensation) {
        LOG.warn("No se pudo borrar la key de la credencial {} tras fallar el alta", id, compensation);
      }
      throw failure;
    }
  }

  /** Nombre o URL ya usados en el alcance: CredentialConflictException.
   * @param course curso del alcance, o {@code null} si es global
   * @param providerKey protocolo
   * @param name nombre pedido
   * @param configuration configuración pedida (puede traer {@code baseUrl})
   * @param excludeId credencial que se edita, o {@code null} en un alta */
  void ensureUnique(UUID course, String providerKey, String name, Map<String, String> configuration, UUID excludeId) {
    if (admin.nameTaken(course, name, excludeId)) {
      throw new CredentialConflictException("display_name", "Ya hay un proveedor con ese nombre.");
    }
    String baseUrl = configuration.get("baseUrl");
    if (baseUrl != null && !baseUrl.isBlank() && admin.endpointTaken(course, providerKey, baseUrl, excludeId)) {
      throw new CredentialConflictException("baseUrl", "Ya hay un proveedor con esa URL.");
    }
  }

  /** Muestra los 4 primeros y 4 últimos caracteres del primer campo secreto,
   * como {@code gsk_••••a91F}; una key corta no muestra nada.
   * @param descriptor protocolo, para saber qué campos son secretos
   * @param values secretos cargados
   * @return la máscara, o {@code "No necesita clave"} si no hay secretos */
  static String mask(ProviderDescriptor descriptor, Map<String, String> values) {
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
   * @param courseCohortId curso dueño, o {@code null} si es global */
  public record NewCredentialCommand(
      String providerKey, String displayName, Map<String, String> configuration, Map<String, String> secrets,
      UUID courseCohortId) { }
}
