package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CredentialInUseException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ModelLimitException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ModelNotRegistrableException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.CredentialScope;
import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderAdminFact.Changes;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorNoticePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyActivationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCatalogPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialAdminPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.Credential;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.SecretHandle;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.SecretSlot;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.VaultSecret;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.RecommendedModels;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** Mantenimiento de proveedores de la maqueta de Proveedores LLM (ADR-027):
 * editar, probar y rotar la key, quitar, modelos por proveedor y estado del Vault. */
@Service
public class ProviderCredentialAdminService {
  /** Audit trail of operator changes to deployment limits; no secrets. */
  private static final Logger LOG = LoggerFactory.getLogger(ProviderCredentialAdminService.class);
  /** Modelos registrados que admite cada proveedor. */
  static final int MAX_MODELS_PER_PROVIDER = 3;

  /** Nanosegundos por milisegundo, para medir la prueba de conexión. */
  private static final long NANOS_PER_MILLI = 1_000_000L;
  /** Espera máxima de la prueba de una key por inferencia. */
  private static final long CHAT_PROBE_SECONDS = 20;
  /** Estado HTTP histórico de las entradas inválidas de este servicio (422). */
  private static final int HTTP_UNPROCESSABLE = 422;
  /** Tipo de los modelos de embeddings. */
  private static final String EMBEDDING = "embedding";
  /** Mensaje cuando el modelo indicado no existe. */
  private static final String MODEL_NOT_FOUND = "El modelo no existe";

  /** Credenciales y modelos. */
  private final ProviderCredentialPort repository;

  /** Unicidad, edición, rotación y usos. */
  private final ProviderCredentialAdminPort admin;

  /** Alta y reglas compartidas (unicidad, máscara). */
  private final ProviderCredentialService credentials;

  /** Dónde están las API keys. */
  private final ProviderSecretStorePort secrets;

  /** Protocolos instalados. */
  private final ProviderCatalogPort registry;

  /** Caché de pruebas de credenciales guardadas. */
  private final ConnectionTestResults results;
  /** Despierta lo que la política retenía, o {@code null}. */
  private ar.edu.utn.frc.tup.piv.llm.application.worker.AiHoldWakeup holdWakeup;

  /** Modelos que el servidor permite descubrir y registrar. */
  private final DiscoveryAllowlist allowlist;
  /** Activaciones de la key personal por curso; nulas en los tests que no las usan. */
  private PersonalKeyActivationPort activations;
  /** Avisos de cambio de evaluador a los cursos; nulos en los tests que no los usan. */
  private CourseEvaluatorNoticePort evaluatorNotices;
  /** Auditoría de editar, rotar y quitar, en la transacción del cambio. */
  private final ProviderAdminAuditTrail trail;

  /** @param repositoryParam credenciales y modelos
   * @param adminParam unicidad, edición, rotación y usos
   * @param credentialsParam reglas compartidas con el alta
   * @param secretsParam almacén de API keys
   * @param registryParam protocolos instalados
   * @param discoveryParam caché de pruebas guardadas y modelos permitidos */
  public ProviderCredentialAdminService(
      ProviderCredentialPort repositoryParam, ProviderCredentialAdminPort adminParam,
      ProviderCredentialService credentialsParam, ProviderSecretStorePort secretsParam, ProviderCatalogPort registryParam,
      ProviderDiscovery discoveryParam) {
    this.repository = repositoryParam;
    this.admin = adminParam;
    this.credentials = credentialsParam;
    this.secrets = secretsParam;
    this.registry = registryParam;
    this.results = discoveryParam.results();
    this.allowlist = discoveryParam.allowlist();
    // El mismo rastro del alta: una sola auditoría para todo el ciclo de vida.
    this.trail = credentialsParam.auditTrail();
  }

  /** Edita nombre y configuración (por ejemplo la URL) sin tocar la key.
   * @param course curso del alcance, o {@code null} si es global
   * @param id proveedor activo del alcance
   * @param edit nombre y configuración nuevos; nulos conservan los actuales
   * @param actor quien edita
   * @return el proveedor actualizado */
  public CredentialView update(UUID course, UUID id, CredentialEdit edit, CallerIdentity actor) {
    return update(CredentialScope.course(course), id, edit, actor);
  }

  private CredentialView update(CredentialScope scope, UUID id, CredentialEdit edit, CallerIdentity actor) {
    Credential current = active(scope, id);
    String displayName = edit.displayName();
    Map<String, String> configuration = edit.configuration();
    String name = displayName == null || displayName.isBlank() ? current.displayName() : displayName.trim();
    Map<String, String> config = configuration == null ? current.configuration() : Map.copyOf(configuration);
    Changes changes = Changes.between(current.displayName(), current.configuration(), name, config);
    if (changes.none()) {
      // Sin diferencias no se escribe ni se audita: no hubo modificación.
      return view(current);
    }
    var adapter = registry.required(current.providerKey());
    adapter.validate(new ProviderCredentialMaterial(
        current.providerKey(), config, secrets.resolve(current.secretHandle())));
    credentials.ensureUnique(scope, name, id);
    trail.updated(current, changes, actor, () -> admin.updateDetails(id, name, config, actor.delegatedUserId()));
    results.invalidate(id);
    return view(active(scope, id));
  }

  /** "Probar y rotar": si el proveedor rechaza la key nueva, sigue la actual.
   * @param course curso del alcance, o {@code null} si es global
   * @param id proveedor activo del alcance
   * @param newSecrets secretos nuevos
   * @param actor quien rota
   * @return el proveedor con la máscara y la fecha de rotación nuevas */
  public CredentialView rotate(UUID course, UUID id, Map<String, String> newSecrets, CallerIdentity actor) {
    return rotate(CredentialScope.course(course), id, newSecrets, actor);
  }

  private CredentialView rotate(CredentialScope scope, UUID id, Map<String, String> newSecrets,
      CallerIdentity actor) {
    Credential current = active(scope, id);
    var adapter = registry.required(current.providerKey());
    var material = new ProviderCredentialMaterial(current.providerKey(), current.configuration(), newSecrets);
    adapter.validate(material);
    adapter.discoverModels(material);
    var stored = secrets.store(new SecretSlot(id, current.courseCohortId(), current.ownerUserId(),
        current.organizationId(), current.secretHandle()), newSecrets);
    String mask = ProviderCredentialService.mask(adapter.descriptor(), newSecrets);
    // La key nueva ya está guardada: recién ahí se registra la rotación.
    try {
      trail.rotated(current, actor, () -> admin.rotate(id, stored, mask, actor.delegatedUserId()));
    } catch (RuntimeException failure) {
      // La base sigue apuntando a la versión anterior, que el almacén conserva:
      // se sigue usando la key de antes, con su máscara y su fecha. La falla
      // completa la registra quien responde el error.
      LOG.error("No se registró la rotación de la credencial {}: sigue vigente la key anterior y la nueva"
          + " no quedó en uso", id);
      throw failure;
    }
    results.invalidate(id);
    // Una key rotada puede volver a servir lo que la política retenía.
    wakeHeldWork(current.courseCohortId());
    return view(active(scope, id));
  }

  // Una key propia sirve a varios cursos: sin curso se revisa todo lo retenido.
  private void wakeHeldWork(UUID course) {
    if (holdWakeup == null) {
      return;
    }
    if (course == null) {
      holdWakeup.review();
    } else {
      holdWakeup.wake(course);
    }
  }

  /** @param wakeupParam despierta lo que la política retenía */
  @org.springframework.beans.factory.annotation.Autowired(required = false)
  void setHoldWakeup(ar.edu.utn.frc.tup.piv.llm.application.worker.AiHoldWakeup wakeupParam) {
    this.holdWakeup = wakeupParam;
  }

  /** Quita un proveedor que ninguna función usa: archiva sus modelos, lo
   * deshabilita y, con la baja confirmada, borra su key del Vault.
   * @param course curso del alcance, o {@code null} si es global
   * @param id proveedor activo del alcance
   * @param actor quien lo quita
   * @throws CredentialInUseException si alguna función usa sus modelos */
  public void remove(UUID course, UUID id, CallerIdentity actor) {
    remove(CredentialScope.course(course), id, actor);
  }

  private void remove(CredentialScope scope, UUID id, CallerIdentity actor) {
    Credential current = owned(scope, id);
    if (!"ACTIVE".equals(current.state())) {
      // Compatibilidad con el contrato previo: quitar una ya quitada es 409, no
      // 404.
      throw new CodedException(
          CatalogCodes.LLM_CREDENTIAL_NOT_ACTIVE,
          "La credencial no está activa",
          Map.of("credentialId", id));
    }
    var usages = admin.usages(id);
    if (!usages.isEmpty()) {
      throw new CredentialInUseException(
          "No se puede quitar mientras una función lo use.",
          usages.stream().map(u -> u.function() + " · " + u.role() + " · " + u.modelId()
              + (u.courseCohortId() == null ? "" : " · curso " + u.courseCohortId())).toList());
    }
    // Los rechazos (404 y 409) ya salieron: se audita la deshabilitación confirmada.
    trail.disabled(current, actor, () -> {
      admin.archiveModelsOf(id);
      repository.disable(id);
    });
    // La key se borra con la baja ya confirmada: si la transacción falla, la
    // credencial sigue activa y con su secreto.
    destroyRemovedSecret(id, current.secretHandle());
    results.invalidate(id);
  }

  // La baja ya quedó: un Vault caído deja una key sin dueño para borrar a mano,
  // no una credencial activa sin secreto.
  private void destroyRemovedSecret(UUID id, SecretHandle handle) {
    if (!(handle instanceof VaultSecret)) {
      return;
    }
    try {
      secrets.destroy(handle);
    } catch (RuntimeException failure) {
      LOG.error("La credencial {} quedó deshabilitada pero su key sigue en el Vault: hay que borrarla a mano",
          id, failure);
    }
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

  /** Prueba una key con una inferencia de un token (hosts sin /models).
   * @param providerKey protocolo instalado
   * @param configuration configuración pública (URL del despliegue)
   * @param secretsToTry secretos a probar
   * @param modelId modelo de la inferencia
   * @return latencia de la inferencia, sin modelos */
  public ConnectionResult testChat(String providerKey, Map<String, String> configuration,
      Map<String, String> secretsToTry, String modelId) {
    var material = new ProviderCredentialMaterial(registry.required(providerKey).descriptor().key(),
        configuration, secretsToTry);
    var adapter = registry.required(providerKey);
    adapter.validate(material);
    var invocation = new ProviderInvocation(modelId, "ping",
        new InferenceSettings("byok-probe", null, null, null, null, false, 1), Duration.ofSeconds(CHAT_PROBE_SECONDS), null, false)
        .withoutProviderStorage();
    long start = System.nanoTime();
    adapter.invoke(material, invocation);
    return new ConnectionResult((System.nanoTime() - start) / NANOS_PER_MILLI, List.of());
  }

  /** @param modelId id que publica el proveedor
   * @return {@code true} si el servidor permite descubrirlo y registrarlo */
  public boolean discoverable(String modelId) {
    return allowlist.allowed(modelId);
  }

  /** "Probar conexión" de un proveedor ya cargado, con su key del Vault.
   * Repetida dentro del minuto devuelve el último resultado sin llamar al proveedor.
   * @param course curso del alcance, o {@code null} si es global
   * @param id proveedor activo del alcance
   * @return latencia y modelos que ofrece el proveedor */
  public ConnectionResult testConnection(UUID course, UUID id) {
    return testConnection(CredentialScope.course(course), id);
  }

  private ConnectionResult testConnection(CredentialScope scope, UUID id) {
    Credential current = active(scope, id);
    var result = results.cached(id, () -> probe(new ProviderCredentialMaterial(
        current.providerKey(), current.configuration(), secrets.resolve(current.secretHandle()))));
    // Con el proveedor lleno (3 modelos activos) solo se ofrecen los
    // registrados:
    // los demás no se podrían registrar. Se filtra después de la caché porque
    // quitar o registrar un modelo cambia el cupo sin invalidar el resultado.
    var live = admin.liveModels(id);
    if (live.size() < MAX_MODELS_PER_PROVIDER) {
      return result;
    }
    Set<String> registered = live.stream().map(ProviderCredentialAdminPort.Model::modelId).collect(Collectors.toSet());
    return new ConnectionResult(result.latencyMs(),
        result.models().stream().filter(m -> registered.contains(m.modelId())).toList());
  }

  /** Registra un modelo permitido para poder asignarlo; hasta 3 por proveedor.
   * @param course curso del alcance, o {@code null} si es global
   * @param id proveedor activo del alcance
   * @param modelId modelo del proveedor
   * @param kind chat, embedding o moderation; nulo lo infiere del nombre
   * @return el modelo registrado (o el que ya estaba) */
  public RegisteredModel registerModel(UUID course, UUID id, String modelId, String kind) {
    return registerModel(CredentialScope.course(course), id, modelId, kind);
  }

  private RegisteredModel registerModel(CredentialScope scope, UUID id, String modelId, String kind) {
    Credential current = active(scope, id);
    String model = modelId.trim();
    // La misma lista que "Probar conexión": por API no se registra un modelo de
    // chat que el selector no ofrece. Los embeddings no pasan por esa lista,
    // pero pedir kind embedding no alcanza: el nombre tiene que decirlo, salvo en
    // un proveedor que solo genera embeddings (ONNX local). Una
    // credencial reservada a la moderación (OpenAI oficial) tampoco los
    // registra.
    var adapter = registry.required(current.providerKey());
    boolean embeddingOnly = adapter.embeddingOnly();
    String requestedKind = embeddingOnly && (kind == null || kind.isBlank()) ? EMBEDDING : kind;
    String resolvedKind = kindOf(model, requestedKind);
    if (embeddingOnly && !EMBEDDING.equals(resolvedKind)) {
      throw new ModelNotRegistrableException(
          "El proveedor de «" + current.displayName() + "» solo genera embeddings.");
    }
    // Los archivados que una función todavía usa se muestran, pero no ocupan
    // lugar ni se devuelven como el modelo registrado.
    var existing = admin.liveModels(id);
    var same = existing.stream().filter(m -> m.modelId().equals(model)).findFirst();
    if (same.isPresent()) {
      if (!resolvedKind.equals(same.get().kind())) {
        throw new ModelNotRegistrableException(
            "El modelo " + model + " ya está registrado como " + same.get().kind()
                + "; quitalo y volvé a registrarlo como " + resolvedKind + ".");
      }
      return new RegisteredModel(same.get().id(), same.get().modelId(), same.get().kind());
    }
    if (!allowlist.allowed(model)) {
      throw new CodedException(
              CatalogCodes.LLM_MODEL_NOT_ENABLED,
              "El modelo " + model + " no está habilitado en este servidor.",
              Map.of("modelId", model))
          .withHttpStatus(HTTP_UNPROCESSABLE);
    }
    boolean embedding = EMBEDDING.equals(resolvedKind) && (embeddingOnly || ModelKinds.namedEmbedding(model));
    boolean registrable = embedding
        ? adapter.registersEmbeddings(current.configuration())
        : adapter.isRegistrable(current.configuration(), model);
    if (!registrable) {
      throw new ModelNotRegistrableException(
          "El modelo " + model + " no está disponible en «" + current.displayName() + "».");
    }
    if (existing.size() >= MAX_MODELS_PER_PROVIDER) {
      throw new ModelLimitException("Este proveedor ya tiene 3 modelos activos (los archivados que una función usa no cuentan)."
          + " Quitá uno para agregar otro.");
    }
    var saved = admin.register(id, current.providerKey(), model, resolvedKind);
    return new RegisteredModel(saved.id(), saved.modelId(), saved.kind());
  }

  /** Quita un modelo registrado que ninguna función usa.
   * @param course curso del alcance, o {@code null} si es global
   * @param deploymentId modelo registrado
   * @throws CredentialInUseException si una función lo usa */
  public void removeModel(UUID course, UUID deploymentId) {
    removeModel(CredentialScope.course(course), deploymentId);
  }

  /** Sets or clears a global deployment's limit; logged with actor and values.
   * @param deploymentId registered model
   * @param maxRequestTokens positive limit in tokens, or {@code null} for none
   * @param actor user who changes it, or {@code null} for a service
   * @return the limit now in force, or {@code null} when none */
  public Integer replaceRequestLimit(UUID deploymentId, Integer maxRequestTokens, UUID actor) {
    if (maxRequestTokens != null && maxRequestTokens < 1) {
      throw new IllegalArgumentException("max_request_tokens must be positive or null");
    }
    credentialOfModel(CredentialScope.course(null), deploymentId);
    var previous = admin.replaceMaxRequestTokens(deploymentId, maxRequestTokens)
        .orElseThrow(() -> new ResourceNotFoundException(MODEL_NOT_FOUND));
    LOG.info("Deployment {} max_request_tokens changed from {} to {} by {}",
        deploymentId, previous.tokens(), maxRequestTokens, actor);
    return maxRequestTokens;
  }

  // El modelo de otro alcance responde igual que uno que no existe.
  private UUID credentialOfModel(CredentialScope scope, UUID deploymentId) {
    UUID credential = admin.credentialOf(deploymentId);
    Optional.ofNullable(credential).flatMap(id -> inScope(scope, id))
        .orElseThrow(() -> new ResourceNotFoundException(MODEL_NOT_FOUND));
    return credential;
  }

  private void removeModel(CredentialScope scope, UUID deploymentId) {
    UUID credential = credentialOfModel(scope, deploymentId);
    var usages = admin.deploymentUsages(deploymentId);
    if (!usages.isEmpty()) {
      throw new CredentialInUseException("No se puede quitar un modelo que una función usa.", usages);
    }
    // Archivado y sin usos: ya no se muestra, así que para el que lo pide no
    // existe.
    if (admin.liveModels(credential).stream().noneMatch(m -> m.id().equals(deploymentId))) {
      throw new ResourceNotFoundException(MODEL_NOT_FOUND);
    }
    repository.archiveCandidate(deploymentId);
  }

  /** "Mis keys" (HU 10110): las keys del docente, que usa en cualquier curso
   * donde sea docente activo. Cada docente maneja solo las suyas.
   * @param owner docente dueño
   * @return sus keys como tarjetas, con modelos y usos en todos sus cursos */
  public List<CredentialCard> myCards(UUID owner) {
    return cards(admin.ownedCredentialIds(owner));
  }

  /** @param owner docente dueño
   * @param id una de sus keys
   * @param edit nombre y configuración nuevos; nulos conservan los actuales
   * @return la key actualizada */
  public CredentialView updateMine(CallerIdentity owner, UUID id, CredentialEdit edit) {
    return update(CredentialScope.owner(owner.delegatedUserId()), id, edit, owner);
  }

  /** "Probar y rotar" una key propia: cambia en todos los cursos que la usan.
   * @param owner docente dueño
   * @param id una de sus keys
   * @param newSecrets secretos nuevos
   * @return la key con la máscara nueva */
  public CredentialView rotateMine(CallerIdentity owner, UUID id, Map<String, String> newSecrets) {
    return rotate(CredentialScope.owner(owner.delegatedUserId()), id, newSecrets, owner);
  }

  /** @param owner docente dueño
   * @param id una de sus keys, que ninguna función use */
  public void removeMine(CallerIdentity owner, UUID id) {
    remove(CredentialScope.owner(owner.delegatedUserId()), id, owner);
    if (activations != null) {
      activations.deleteByCredential(id);
    }
  }

  /** Al quitar una key personal o uno de sus modelos, deja de estar activado en
   * los cursos (decisión del 2026-10-21).
   * @param activationsParam activaciones de la key personal por curso */
  @org.springframework.beans.factory.annotation.Autowired(required = false)
  void setActivations(PersonalKeyActivationPort activationsParam) {
    this.activations = activationsParam;
  }

  /** @param noticesParam avisos de cambio de evaluador a los cursos */
  @org.springframework.beans.factory.annotation.Autowired(required = false)
  void setEvaluatorNotices(CourseEvaluatorNoticePort noticesParam) {
    this.evaluatorNotices = noticesParam;
  }

  /** Archiva un candidato del evaluador. Los cursos que lo tenían fijado siguen
   * evaluando con él, porque archivar no lo apaga, y reciben el aviso que les
   * ofrece el evaluador vigente. Sin el aviso quedaban fijados en un modelo que
   * el admin ya no ve y el docente no se enteraba (incidente del 2026-11-19).
   * @param deploymentId candidato a archivar
   * @param actorId admin que lo archiva */
  public void archiveEvaluatorCandidate(UUID deploymentId, UUID actorId) {
    repository.archiveCandidate(deploymentId);
    if (evaluatorNotices != null) {
      int notified = evaluatorNotices.notifyCoursesPinnedTo(deploymentId, actorId);
      if (notified > 0) {
        LOG.info("Candidato {} archivado: {} cursos lo tienen fijado y recibieron el aviso", deploymentId, notified);
      }
    }
  }

  /** @param owner docente dueño
   * @param id una de sus keys
   * @return latencia y modelos que ofrece el proveedor */
  public ConnectionResult testMine(UUID owner, UUID id) {
    return testConnection(CredentialScope.owner(owner), id);
  }

  /** @param owner docente dueño
   * @param id una de sus keys
   * @param modelId modelo del proveedor
   * @param kind chat, embedding o moderation; nulo lo infiere del nombre
   * @return el modelo registrado (o el que ya estaba) */
  public RegisteredModel registerMine(UUID owner, UUID id, String modelId, String kind) {
    return registerModel(CredentialScope.owner(owner), id, modelId, kind);
  }

  /** @param owner docente dueño
   * @param deploymentId modelo de una de sus keys, que ninguna función use */
  public void removeMyModel(UUID owner, UUID deploymentId) {
    removeModel(CredentialScope.owner(owner), deploymentId);
    if (activations != null) {
      activations.deleteByDeployment(deploymentId);
    }
  }

  /** @param id proveedor
   * @return modelos registrados del proveedor */
  public List<RegisteredModel> models(UUID id) {
    return admin.models(id).stream()
        .map(m -> new RegisteredModel(m.id(), m.modelId(), m.kind(), m.limitsSource())).toList();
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

  /** @param modelId modelo del proveedor
   * @param kind tipo pedido, o {@code null}
   * @return el tipo del modelo, según {@link ModelKinds#of} */
  static String kindOf(String modelId, String kind) {
    return ModelKinds.of(modelId, kind);
  }

  private ConnectionResult probe(ProviderCredentialMaterial material) {
    var adapter = registry.required(material.providerKey());
    adapter.validate(material);
    long start = System.nanoTime();
    var models = adapter.discoverModels(material);
    long latency = (System.nanoTime() - start) / NANOS_PER_MILLI;
    // Un proveedor embedding-only vectoriza todo lo que publica: no se infiere
    // el tipo por nombre ni se lo valida como clasificador, porque el
    // descubrimiento nunca debe fallar por cómo se llama el modelo.
    boolean embeddingOnly = adapter.embeddingOnly();
    return new ConnectionResult(latency, models.stream()
        .filter(m -> allowlist.allowed(m.modelId()))
        .map(m -> new DiscoveredModel(m.modelId(), m.displayName(),
            embeddingOnly ? EMBEDDING : kindOf(m.modelId(), null),
            RecommendedModels.functionsFor(m.modelId()))).toList());
  }

  /** Proveedores con sus modelos y usos, para las tarjetas de un curso.
   * @param course curso
   * @return las tarjetas de los proveedores activos del curso */
  public List<CredentialCard> cards(UUID course) {
    return cards(admin.activeCredentialIds(course));
  }

  private List<CredentialCard> cards(List<UUID> ids) {
    return ids.stream()
        .map(id -> repository.get(id).orElseThrow())
        .map(c -> new CredentialCard(view(c), models(c.id()), usages(c.id())))
        .toList();
  }

  private Credential active(CredentialScope scope, UUID id) {
    Credential found = owned(scope, id);
    if (!"ACTIVE".equals(found.state())) {
      throw new ResourceNotFoundException("El proveedor no existe");
    }
    return found;
  }

  // ADR-027: global, cada curso y cada docente ("Mis keys") son alcances
  // separados. El global es de una organización: la key de otra no existe para
  // quien pide. El curso y el docente ya los acotó su autorización.
  private Optional<Credential> inScope(CredentialScope scope, UUID id) {
    return repository.get(id)
        .filter(c -> scope.owns(c.courseCohortId(), c.ownerUserId()))
        .filter(c -> scope.ownerUserId() == null || "USER".equals(c.scopeName()))
        .filter(c -> (!scope.organizationWide() && scope.ownerUserId() == null)
            || repository.inRequestOrganization(id));
  }

  private Credential owned(CredentialScope scope, UUID id) {
    return inScope(scope, id).orElseThrow(() -> new ResourceNotFoundException("El proveedor no existe"));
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
   * @param kind {@code chat}, {@code embedding} o {@code moderation}
   * @param recommendedFor funciones para las que es el modelo recomendado;
   *     vacía si ninguna */
  public record DiscoveredModel(String modelId, String displayName, String kind, List<String> recommendedFor) { }

  /** @param id modelo registrado
   * @param modelId modelo del proveedor
   * @param kind {@code chat}, {@code embedding} o {@code moderation}
   * @param limitsSource PROVIDER, MANUAL o nulo */
  public record RegisteredModel(UUID id, String modelId, String kind, String limitsSource) {
    /** Modelo sin límites certificados.
     * @param idParam modelo registrado
     * @param modelIdParam modelo del proveedor
     * @param kindParam tipo del modelo */
    public RegisteredModel(UUID idParam, String modelIdParam, String kindParam) {
      this(idParam, modelIdParam, kindParam, null);
    }
  }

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
