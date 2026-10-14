package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.ProviderRegistry;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.RoutingSecretStore;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialAdminRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository.Credential;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CredentialInUseException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ModelLimitException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.SecretSlot;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.VaultSecret;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Mantenimiento de proveedores de la maqueta de Proveedores LLM (ADR-027):
 * editar, probar y rotar la key, quitar, modelos por proveedor y estado del Vault. */
@Service
public class ProviderCredentialAdminService {
  /** Modelos registrados que admite cada proveedor. */
  static final int MAX_MODELS_PER_PROVIDER = 3;

  /** Nanosegundos por milisegundo, para medir la prueba de conexión. */
  private static final long NANOS_PER_MILLI = 1_000_000L;

  /** Credenciales y modelos. */
  private final ProviderCredentialRepository repository;

  /** Unicidad, edición, rotación y usos. */
  private final ProviderCredentialAdminRepository admin;

  /** Alta y reglas compartidas (unicidad, máscara). */
  private final ProviderCredentialService credentials;

  /** Dónde están las API keys. */
  private final RoutingSecretStore secrets;

  /** Protocolos instalados. */
  private final ProviderRegistry registry;

  /** @param repositoryParam credenciales y modelos
   * @param adminParam unicidad, edición, rotación y usos
   * @param credentialsParam reglas compartidas con el alta
   * @param secretsParam almacén de API keys
   * @param registryParam protocolos instalados */
  public ProviderCredentialAdminService(
      ProviderCredentialRepository repositoryParam, ProviderCredentialAdminRepository adminParam,
      ProviderCredentialService credentialsParam, RoutingSecretStore secretsParam, ProviderRegistry registryParam) {
    this.repository = repositoryParam;
    this.admin = adminParam;
    this.credentials = credentialsParam;
    this.secrets = secretsParam;
    this.registry = registryParam;
  }

  /** Edita nombre y configuración (por ejemplo la URL) sin tocar la key.
   * @param course curso del alcance, o {@code null} si es global
   * @param id proveedor activo del alcance
   * @param edit nombre y configuración nuevos; nulos conservan los actuales
   * @param actor usuario que edita
   * @return el proveedor actualizado */
  public CredentialView update(UUID course, UUID id, CredentialEdit edit, UUID actor) {
    Credential current = active(course, id);
    String displayName = edit.displayName();
    Map<String, String> configuration = edit.configuration();
    String name = displayName == null || displayName.isBlank() ? current.displayName() : displayName.trim();
    Map<String, String> config = configuration == null ? current.configuration() : Map.copyOf(configuration);
    var adapter = registry.required(current.providerKey());
    adapter.validate(new ProviderCredentialMaterial(
        current.providerKey(), config, secrets.resolve(current.secretHandle())));
    credentials.ensureUnique(current.courseCohortId(), current.providerKey(), name, config, id);
    admin.updateDetails(id, name, config, actor);
    return view(active(course, id));
  }

  /** "Probar y rotar": si el proveedor rechaza la key nueva, sigue la actual.
   * @param course curso del alcance, o {@code null} si es global
   * @param id proveedor activo del alcance
   * @param newSecrets secretos nuevos
   * @param actor usuario que rota
   * @return el proveedor con la máscara y la fecha de rotación nuevas */
  public CredentialView rotate(UUID course, UUID id, Map<String, String> newSecrets, UUID actor) {
    Credential current = active(course, id);
    var adapter = registry.required(current.providerKey());
    var material = new ProviderCredentialMaterial(current.providerKey(), current.configuration(), newSecrets);
    adapter.validate(material);
    adapter.discoverModels(material);
    var stored = secrets.store(new SecretSlot(id, current.courseCohortId()), newSecrets);
    admin.rotate(id, stored, ProviderCredentialService.mask(adapter.descriptor(), newSecrets), actor);
    return view(active(course, id));
  }

  /** Quita un proveedor que ninguna función usa: borra su key del Vault,
   * archiva sus modelos y lo deshabilita.
   * @param course curso del alcance, o {@code null} si es global
   * @param id proveedor activo del alcance
   * @throws CredentialInUseException si alguna función usa sus modelos */
  public void remove(UUID course, UUID id) {
    Credential current = owned(course, id);
    if (!"ACTIVE".equals(current.state())) {
      // Compatibilidad con el contrato previo: quitar una ya quitada es 409, no 404.
      throw new IllegalStateException("La credencial no está activa");
    }
    var usages = admin.usages(id);
    if (!usages.isEmpty()) {
      throw new CredentialInUseException(
          "No se puede quitar mientras una función lo use.",
          usages.stream().map(u -> u.function() + " · " + u.role() + " · " + u.modelId()
              + (u.courseCohortId() == null ? "" : " · curso " + u.courseCohortId())).toList());
    }
    if (current.secretHandle() instanceof VaultSecret) {
      secrets.destroy(current.secretHandle());
    }
    admin.archiveModelsOf(id);
    repository.disable(id);
  }

  /** Prueba una key antes de guardarla (paso "Probar conexión" del alta).
   * @param providerKey protocolo instalado
   * @param configuration configuración pública
   * @param secretsToTry secretos a probar; no se guardan
   * @return latencia y modelos que ofrece el proveedor */
  public ConnectionResult testConnection(
      String providerKey, Map<String, String> configuration, Map<String, String> secretsToTry) {
    return probe(new ProviderCredentialMaterial(registry.required(providerKey).descriptor().key(),
        configuration, secretsToTry));
  }

  /** "Probar conexión" de un proveedor ya cargado, con su key del Vault.
   * @param course curso del alcance, o {@code null} si es global
   * @param id proveedor activo del alcance
   * @return latencia y modelos que ofrece el proveedor */
  public ConnectionResult testConnection(UUID course, UUID id) {
    Credential current = active(course, id);
    return probe(new ProviderCredentialMaterial(
        current.providerKey(), current.configuration(), secrets.resolve(current.secretHandle())));
  }

  /** Registra un modelo del proveedor para poder asignarlo; hasta 3 por proveedor.
   * @param course curso del alcance, o {@code null} si es global
   * @param id proveedor activo del alcance
   * @param modelId modelo del proveedor
   * @param kind {@code chat} o {@code embedding}; nulo lo infiere del nombre
   * @return el modelo registrado (o el que ya estaba) */
  public RegisteredModel registerModel(UUID course, UUID id, String modelId, String kind) {
    Credential current = active(course, id);
    String model = modelId.trim();
    var existing = admin.models(id);
    var same = existing.stream().filter(m -> m.modelId().equals(model)).findFirst();
    if (same.isPresent()) {
      return new RegisteredModel(same.get().id(), same.get().modelId(), same.get().kind());
    }
    if (existing.size() >= MAX_MODELS_PER_PROVIDER) {
      throw new ModelLimitException("Este proveedor ya tiene 3 modelos. Quitá uno para agregar otro.");
    }
    var saved = admin.register(id, current.providerKey(), model, kindOf(model, kind));
    return new RegisteredModel(saved.id(), saved.modelId(), saved.kind());
  }

  /** Quita un modelo registrado que ninguna función usa.
   * @param course curso del alcance, o {@code null} si es global
   * @param deploymentId modelo registrado
   * @throws CredentialInUseException si una función lo usa */
  public void removeModel(UUID course, UUID deploymentId) {
    UUID credential = admin.credentialOf(deploymentId);
    if (credential == null) {
      throw new ResourceNotFoundException("El modelo no existe");
    }
    owned(course, credential);
    var usages = admin.deploymentUsages(deploymentId);
    if (!usages.isEmpty()) {
      throw new CredentialInUseException("No se puede quitar un modelo que una función usa.", usages);
    }
    repository.archiveCandidate(deploymentId);
  }

  /** @param id proveedor
   * @return modelos registrados del proveedor */
  public List<RegisteredModel> models(UUID id) {
    return admin.models(id).stream().map(m -> new RegisteredModel(m.id(), m.modelId(), m.kind())).toList();
  }

  /** @param id proveedor
   * @return qué funciones usan sus modelos ("Usado por") */
  public List<Usage> usages(UUID id) {
    return admin.usages(id).stream()
        .map(u -> new Usage(u.function(), u.role(), u.deploymentId(), u.modelId(), u.courseCohortId())).toList();
  }

  /** @return dónde se guardan las keys y si responde (línea de estado) */
  public SecretStoreStatus status() {
    return secrets.writesToVault()
        ? new SecretStoreStatus("VAULT", secrets.vaultReachable())
        : new SecretStoreStatus("LOCAL", true);
  }

  /** {@code embedding} si se pide o si el nombre lo dice; si no, {@code chat}.
   * @param modelId modelo del proveedor
   * @param kind tipo pedido, o {@code null}
   * @return el tipo del modelo */
  static String kindOf(String modelId, String kind) {
    if (kind != null && !kind.isBlank()) {
      String normalized = kind.trim().toLowerCase(Locale.ROOT);
      if (!"chat".equals(normalized) && !"embedding".equals(normalized)) {
        throw new IllegalArgumentException("kind debe ser chat o embedding");
      }
      return normalized;
    }
    return modelId.toLowerCase(Locale.ROOT).contains("embed") ? "embedding" : "chat";
  }

  private ConnectionResult probe(ProviderCredentialMaterial material) {
    var adapter = registry.required(material.providerKey());
    adapter.validate(material);
    long start = System.nanoTime();
    var models = adapter.discoverModels(material);
    long latency = (System.nanoTime() - start) / NANOS_PER_MILLI;
    return new ConnectionResult(latency, models.stream()
        .map(m -> new DiscoveredModel(m.modelId(), m.displayName(), kindOf(m.modelId(), null))).toList());
  }

  /** Proveedores con sus modelos y usos, para las tarjetas de un curso.
   * @param course curso
   * @return las tarjetas de los proveedores activos del curso */
  public List<CredentialCard> cards(UUID course) {
    return admin.activeCredentialIds(course).stream()
        .map(id -> repository.get(id).orElseThrow())
        .map(c -> new CredentialCard(view(c), models(c.id()), usages(c.id())))
        .toList();
  }

  private Credential active(UUID course, UUID id) {
    Credential found = owned(course, id);
    if (!"ACTIVE".equals(found.state())) {
      throw new ResourceNotFoundException("El proveedor no existe");
    }
    return found;
  }

  // ADR-027: global (curso nulo) y cada curso son alcances separados.
  private Credential owned(UUID course, UUID id) {
    return repository.get(id)
        .filter(c -> Objects.equals(c.courseCohortId(), course))
        .orElseThrow(() -> new ResourceNotFoundException("El proveedor no existe"));
  }

  private static CredentialView view(Credential c) {
    return new CredentialView(c.id(), c.providerKey(), c.displayName(), new HashMap<>(c.configuration()),
        c.mask(), c.state(), c.createdAt(), c.status().rotatedAt());
  }

  // Proveedor como lo muestra la tarjeta: datos, máscara, estado y fechas.
  public record CredentialView(UUID id, String providerKey, String displayName, Map<String, String> configuration,
      String mask, String state, Instant createdAt, Instant rotatedAt) { }

  /** @param displayName nombre nuevo, o {@code null} para conservarlo
   * @param configuration configuración nueva, o {@code null} para conservarla */
  public record CredentialEdit(String displayName, Map<String, String> configuration) { }

  /** @param view datos del proveedor
   * @param models modelos registrados
   * @param usages funciones que usan sus modelos */
  public record CredentialCard(CredentialView view, List<RegisteredModel> models, List<Usage> usages) { }

  /** @param latencyMs cuánto tardó el proveedor en responder
   * @param models modelos que ofrece */
  public record ConnectionResult(long latencyMs, List<DiscoveredModel> models) { }

  /** @param modelId modelo del proveedor
   * @param displayName nombre visible
   * @param kind {@code chat} o {@code embedding} */
  public record DiscoveredModel(String modelId, String displayName, String kind) { }

  /** @param id modelo registrado
   * @param modelId modelo del proveedor
   * @param kind {@code chat} o {@code embedding} */
  public record RegisteredModel(UUID id, String modelId, String kind) { }

  /** @param function función
   * @param role {@code principal}, {@code respaldo N} o {@code candidato}
   * @param deploymentId modelo registrado
   * @param modelId modelo del proveedor
   * @param courseCohortId curso que lo usa, o {@code null} si es global */
  public record Usage(String function, String role, UUID deploymentId, String modelId, UUID courseCohortId) { }

  /** @param store {@code VAULT} o {@code LOCAL}
   * @param reachable si responde */
  public record SecretStoreStatus(String store, boolean reachable) { }
}
