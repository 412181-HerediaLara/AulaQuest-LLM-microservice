package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokModelPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokModelPort.ByokModel;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokProviderPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokProviderPort.CatalogProvider;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokProviderPort.NewProvider;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Alta y baja de proveedores y modelos BYOK del catálogo, sin credencial del
 * sistema. Lo usan el ADMIN (organización) y el PROFESOR (su curso): las reglas
 * viven acá para que las dos rutas validen igual. Gemini y Anthropic entran solo
 * eligiendo el conocido (adaptador nativo); una URL libre es siempre compatible
 * con OpenAI y Codex no entra por acá. */
@Service
public class ByokProviderService {
  /** Estado HTTP de un duplicado o de un host con otra URL. */
  private static final int HTTP_CONFLICT = 409;
  /** Estado HTTP del profesor sin permiso de la organización. */
  private static final int HTTP_FORBIDDEN = 403;
  /** Código del 403 cuando los profesores no pueden agregar. */
  public static final String TEACHERS_OFF = "BYOK_CATALOG_TEACHERS_OFF";
  /** Param del 409 de modelo repetido: dónde ya está cargado. */
  public static final String PARAM_SCOPE = "scope";
  /** Alcance de la organización en el 409 de modelo repetido. */
  public static final String SCOPE_ORGANIZATION = "ORGANIZATION";
  /** Alcance del curso en el 409 de modelo repetido. */
  public static final String SCOPE_COURSE = "COURSE";
  /** Proveedores máximos por curso. */
  static final int MAX_COURSE_PROVIDERS = 10;
  /** Modelos máximos por curso. */
  static final int MAX_COURSE_MODELS = 50;
  /** Proveedores máximos por organización. */
  static final int MAX_ORG_PROVIDERS = 50;
  /** Modelos máximos por organización. */
  static final int MAX_ORG_MODELS = 200;

  /** Proveedores del catálogo. */
  private final ByokProviderPort providers;
  /** Modelos del catálogo. */
  private final ByokModelPort models;
  /** Interruptores de la organización. */
  private final StudentKeySettingsService settings;
  /** Lista fija de proveedores conocidos. */
  private final StudentKeyCatalogProperties knownProps;
  /** Reloj del servicio. */
  private final Clock clock;
  /** Si se admiten URLs http y destinos internos: solo desarrollo y tests. */
  private final boolean insecure;

  /** @param providersParam proveedores del catálogo
   * @param modelsParam modelos del catálogo
   * @param settingsParam interruptores de la organización
   * @param knownParam lista fija de proveedores conocidos
   * @param clockParam reloj
   * @param insecureParam {@code true} solo en desarrollo o tests (http) */
  public ByokProviderService(ByokProviderPort providersParam, ByokModelPort modelsParam,
      StudentKeySettingsService settingsParam, StudentKeyCatalogProperties knownParam, Clock clockParam,
      @Value("${llm.student-keys.allow-insecure-http:false}") boolean insecureParam) {
    this.providers = providersParam;
    this.models = modelsParam;
    this.settings = settingsParam;
    this.knownProps = knownParam;
    this.clock = clockParam;
    this.insecure = insecureParam;
  }

  /** Proveedor pedido: uno de la lista fija, o "otro" con nombre y URL.
   * @param knownId id de la lista fija, o {@code null}
   * @param label nombre para mostrar, solo en "otro"
   * @param baseUrl URL base, solo en "otro" */
  public record ProviderDraft(String knownId, String label, String baseUrl) { }

  /** Modelo pedido.
   * @param provider identificador público del proveedor del catálogo
   * @param modelId identificador del modelo
   * @param acceptRetention si quien lo carga acepta la retención del host */
  public record NewModel(String provider, String modelId, boolean acceptRetention) { }

  /** Proveedor de la organización con la cantidad de sus modelos.
   * @param provider el proveedor
   * @param models modelos de organización que tiene */
  public record OrganizationProvider(CatalogProvider provider, int models) { }

  /** Un proveedor de la lista fija.
   * @param id identificador de la lista
   * @param label nombre para mostrar
   * @param baseUrl URL base compatible con OpenAI */
  public record KnownProvider(String id, String label, String baseUrl) { }

  /** @return la lista fija de proveedores conocidos */
  public List<KnownProvider> known() {
    return knownProps.getKnownProviders().stream()
        .map(entry -> new KnownProvider(entry.id(), entry.label(), entry.baseUrl())).toList();
  }

  /** @param organization organización
   * @return los proveedores vigentes de la organización con sus modelos */
  public List<OrganizationProvider> listOrganization(UUID organization) {
    Map<UUID, Integer> counts = providers.modelCounts(organization);
    return providers.listOrganization(organization).stream()
        .map(found -> new OrganizationProvider(found, counts.getOrDefault(found.id(), 0))).toList();
  }

  /** @param organization organización
   * @param course curso
   * @return los proveedores de la organización y los de ese curso */
  public List<CatalogProvider> listForCourse(UUID organization, UUID course) {
    return providers.listForCourse(organization, course);
  }

  // Alta de un proveedor, o el existente con esa URL. De un curso, uno con
  // courseCohortId nulo es el de la organización (la ruta responde 200).
  // Falla con 403, 409 o 422.
  /** @param organization organización
   * @param courseOrNull curso del PROFESOR, o {@code null} si es del ADMIN
   * @param draft proveedor pedido
   * @param actor quien lo carga
   * @return el proveedor creado o reutilizado */
  @Transactional
  public CatalogProvider createProvider(UUID organization, UUID courseOrNull, ProviderDraft draft, UUID actor) {
    requireMayAdd(organization, courseOrNull);
    providers.lockOrganization(organization);
    KnownProvider chosen = ByokProviderRules.resolveKnown(draft, known());
    String label = chosen != null ? chosen.label() : ByokProviderRules.requireLabel(draft.label());
    boolean nativeKnown = chosen != null
        && !ByokProviderId.OPENAI_COMPATIBLE.equals(ByokProviderId.adapterOf(chosen.id()));
    String url = nativeKnown ? chosen.baseUrl().replaceAll("/+$", "")
        : ByokProviderRules.requireUrl(chosen != null ? chosen.baseUrl() : draft.baseUrl(), insecure);
    String id = nativeKnown ? chosen.id() : ByokProviderId.of(ByokProviderId.OPENAI_COMPATIBLE, url);
    if (id == null || ByokProviderId.reservedForAnother(id, ByokProviderId.adapterOf(id), url)) {
      throw CatalogCodes.unprocessable(nativeKnown ? "El proveedor conocido no se puede cargar en el catálogo."
          : "La URL no corresponde a un proveedor compatible con OpenAI.", "base_url",
          CatalogCodes.VALIDATION_INVALID_VALUE, Map.of());
    }
    // B9: el mismo id con otra URL en cualquier alcance de la organización
    // es un 409. Con BYOK solo del catálogo (ADR-037 D1) los modelos no
    // traen otra URL que la de su proveedor: alcanza con estos.
    List<CatalogProvider> sameId = providers.listAllActive(organization).stream()
        .filter(found -> found.provider().equals(id)).toList();
    sameId.forEach(found -> ByokProviderRules.requireSameUrl(Optional.of(found), url));
    // La de la organización manda sobre la del curso, sin importar el orden.
    Optional<CatalogProvider> reused = sameId.stream().filter(found -> found.courseCohortId() == null).findFirst()
        .or(() -> sameId.stream().filter(found -> found.courseCohortId().equals(courseOrNull)).findFirst());
    if (reused.isPresent()) {
      return reused.get();
    }
    int count = courseOrNull == null ? providers.countOrganization(organization)
        : providers.countCourse(organization, courseOrNull);
    ByokProviderRules.requireBelow(count, courseOrNull == null ? MAX_ORG_PROVIDERS : MAX_COURSE_PROVIDERS, "provider");
    return providers.create(organization,
        new NewProvider(courseOrNull, id, label, url, chosen == null ? null : chosen.id()), actor, clock.instant());
  }

  /** Alta de un modelo ya marcado para el Agente de código.
   * @param organization organización
   * @param courseOrNull curso del PROFESOR, o {@code null} si es del ADMIN
   * @param model proveedor, modelo y aceptación pedidos
   * @param actor quien lo carga
   * @return el modelo creado y marcado */
  @Transactional
  public ByokModel addModel(UUID organization, UUID courseOrNull, NewModel model, UUID actor) {
    requireMayAdd(organization, courseOrNull);
    providers.lockOrganization(organization);
    String modelId = ByokModelService.requireModelId(model.modelId());
    CatalogProvider target = visibleProvider(organization, courseOrNull, model.provider()).orElseThrow(
        () -> CatalogCodes.unprocessable("El proveedor no es del catálogo.", "provider",
            CatalogCodes.VALIDATION_INVALID_VALUE, Map.of()));
    String adapter = ByokProviderId.adapterOf(target.provider());
    RetentionClass retention = RetentionClass.defaultFor(adapter, target.baseUrl());
    boolean noStore = retention == RetentionClass.FORCED_NO_STORE;
    if (!noStore && !model.acceptRetention()) {
      throw CatalogCodes.unprocessable("Hay que aceptar la retención del proveedor.", "accept_retention",
          CatalogCodes.VALIDATION_INVALID_VALUE, Map.of());
    }
    requireNotLoaded(organization, courseOrNull, target, modelId);
    ByokProviderRules.requireBelow(models.countCatalogModels(organization, courseOrNull),
        courseOrNull == null ? MAX_ORG_MODELS : MAX_COURSE_MODELS, "model_id");
    // D4: la organización manda sobre el curso; lo que los cursos ya
    // tenían pasa al de la organización.
    List<UUID> courseCopies = courseOrNull == null ? models.courseCopies(organization, target.provider(), modelId)
        : List.of();
    Instant now = clock.instant();
    ByokModel created = models.addProviderModel(organization, target.id(), courseOrNull, modelId);
    models.markCatalogModel(organization, created.deploymentId(), retention, !noStore, actor, now);
    if (!courseCopies.isEmpty()) {
      models.promoteCourseCopies(organization, courseCopies, created.deploymentId());
    }
    return ByokProviderRules.marked(created, retention, actor, now);
  }

  /** Baja lógica del proveedor y baja de sus modelos (con la regla de
   * {@code removeCatalogModel}: borra o deja deshabilitado).
   * @param organization organización
   * @param courseOrNull curso del PROFESOR, o {@code null} si lo baja el ADMIN
   * @param id proveedor del alcance pedido
   * @throws ResourceNotFoundException 404 si no es de ese alcance */
  @Transactional
  public void removeProvider(UUID organization, UUID courseOrNull, UUID id) {
    providers.lockOrganization(organization);
    if (courseOrNull == null) {
      settings.requireUnlocked(organization);
    }
    CatalogProvider found = providers.find(organization, id)
        .filter(provider -> java.util.Objects.equals(provider.courseCohortId(), courseOrNull))
        .orElseThrow(() -> new ResourceNotFoundException("El proveedor no existe en el alcance pedido."));
    models.removeProviderModels(organization, found.id());
    providers.remove(organization, found.id(), clock.instant());
  }

  /** Baja de un modelo del catálogo; solo el de ese alcance.
   * @param organization organización
   * @param courseOrNull curso del PROFESOR, o {@code null} si lo baja el ADMIN
   * @param deploymentId despliegue del catálogo
   * @throws ResourceNotFoundException 404 si no es de ese alcance */
  public void removeModel(UUID organization, UUID courseOrNull, UUID deploymentId) {
    if (courseOrNull == null) {
      settings.requireUnlocked(organization);
    }
    boolean inScope = courseOrNull == null ? models.catalogModel(organization, deploymentId).isPresent()
        : models.listCourse(organization, courseOrNull).stream()
            .anyMatch(model -> model.deploymentId().equals(deploymentId));
    if (!inScope || !models.removeCatalogModel(organization, deploymentId)) {
      throw new ResourceNotFoundException("El modelo del catálogo no existe en el alcance pedido.");
    }
  }

  // D4: un modelo por proveedor (su id público, no su fila) y alcance; el
  // curso tampoco repite el que la organización ya tiene. El 409 lleva
  // params.scope para que el front diga dónde está cargado.
  private void requireNotLoaded(UUID organization, UUID courseOrNull, CatalogProvider target, String modelId) {
    String scope = null;
    if (models.providerModelExists(organization, target.provider(), null, modelId)) {
      scope = SCOPE_ORGANIZATION;
    } else if (courseOrNull != null
        && models.providerModelExists(organization, target.provider(), courseOrNull, modelId)) {
      scope = SCOPE_COURSE;
    }
    if (scope != null) {
      String where = SCOPE_ORGANIZATION.equals(scope) ? "la organización" : "este curso";
      throw new CodedException(CatalogCodes.CONFLICT,
          "El modelo " + modelId + " ya está cargado en " + target.label() + " en " + where + ".",
          Map.of(PARAM_SCOPE, scope)).withHttpStatus(HTTP_CONFLICT);
    }
  }

  // El profesor agrega solo si la organización lo permite; apagado no impide borrar.
  private void requireMayAdd(UUID organization, UUID courseOrNull) {
    settings.requireUnlocked(organization);
    if (courseOrNull != null && !settings.teachersCanAdd(organization)) {
      throw CodedException.withStatus(HTTP_FORBIDDEN, TEACHERS_OFF,
          "La organización no permite que los profesores agreguen proveedores ni modelos.");
    }
  }

  // El ADMIN ve los de organización; el PROFESOR también los de su curso.
  private Optional<CatalogProvider> visibleProvider(UUID organization, UUID courseOrNull, String provider) {
    String id = provider == null ? "" : provider.trim().toLowerCase(java.util.Locale.ROOT);
    Optional<CatalogProvider> inOrganization = providers.findActive(organization, null, id);
    return inOrganization.isPresent() || courseOrNull == null ? inOrganization
        : providers.findActive(organization, courseOrNull, id);
  }
}
