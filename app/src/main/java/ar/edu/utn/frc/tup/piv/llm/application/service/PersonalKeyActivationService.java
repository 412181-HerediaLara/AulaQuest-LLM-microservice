package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CredentialEconomicAvailabilityPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyActivationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyActivationPort.Activation;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderAvailabilityPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.CredentialEconomicAvailability;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.DecisionModels;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.RecommendedModels;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** "Tu key en este curso" (decisión del 2026-10-21): el docente activa el modelo
 * de una de sus keys personales para el generador (solo sus pedidos) o para el
 * tutor de los alumnos del curso (uno por curso). Nadie más ve los datos de su
 * key: a los otros docentes solo se les dice de quién es el tutor. */
@Service
public class PersonalKeyActivationService {
  /** Param con la función de la key. */
  private static final String FUNCTION = "function";
  /** Param con el modelo que originó la falla. */
  private static final String DEPLOYMENT_ID = "deploymentId";
  /** Tipo de modelo que no responde texto. */
  private static final String EMBEDDING = "embedding";
  /** Clasificador de moderación: tampoco responde texto. */
  private static final String MODERATION = "moderation";
  /** Cuánto hacia atrás se mira la última falla de la key. */
  private static final Duration FAILURE_WINDOW = Duration.ofHours(24);

  /** Activaciones por curso. */
  private final PersonalKeyActivationPort activations;
  /** Modelos con su key, para validar el que se activa. */
  private final CourseModelAssignmentPort models;
  /** Protocolos instalados. */
  private final ProviderAvailabilityPort providers;
  /** Una key personal solo se activa en cursos de su organización. */
  private final PersonalKeyOrganization organizations;
  /** Reloj de la ventana de fallas. */
  private final Clock clock;
  /** Suspensión de las keys por saldo agotado o fallas seguidas, o {@code null}. */
  private CredentialEconomicAvailability availability;
  /** Mismo modelo que el evaluador activo del curso, o {@code null}. */
  private EvaluatorModelEquivalence equivalence;

  /** @param activationsParam activaciones por curso
   * @param modelsParam modelos con su key
   * @param providersParam protocolos instalados
   * @param organizationsParam organización de las keys y de los cursos
   * @param clockParam reloj */
  public PersonalKeyActivationService(PersonalKeyActivationPort activationsParam,
      CourseModelAssignmentPort modelsParam, ProviderAvailabilityPort providersParam,
      PersonalKeyOrganization organizationsParam, Clock clockParam) {
    this.activations = activationsParam;
    this.models = modelsParam;
    this.providers = providersParam;
    this.organizations = organizationsParam;
    this.clock = clockParam;
  }

  /** @param equivalenceParam regla de "mismo modelo" de los evaluadores */
  @org.springframework.beans.factory.annotation.Autowired(required = false)
  void setEquivalence(EvaluatorModelEquivalence equivalenceParam) {
    this.equivalence = equivalenceParam;
  }

  /** @param availabilityParam suspensión de las keys personales */
  @org.springframework.beans.factory.annotation.Autowired(required = false)
  void setAvailability(CredentialEconomicAvailability availabilityParam) {
    this.availability = availabilityParam;
  }

  /** @param course curso
   * @param viewer docente que mira
   * @return su activación del generador y las de los demás usos del curso, en
   *     el orden de {@link PersonalKeyUse} */
  public List<Entry> view(UUID course, UUID viewer) {
    var visible = activations.findAll(course).stream()
        .filter(activation -> activation.use().sharedByCourse()
            || viewer != null && viewer.equals(activation.owner()))
        .sorted(Comparator.comparingInt(activation -> activation.use().ordinal()))
        .toList();
    Instant since = clock.instant().minus(FAILURE_WINDOW);
    var failures = lastFailures(course, viewer, visible, since);
    return visible.stream().map(activation -> entry(activation, viewer, failures.get(
        activation.model().credentialId()))).toList();
  }

  // Una sola consulta para las fallas de lo que ve el docente, en vez de una
  // por activación.
  private Map<UUID, Instant> lastFailures(UUID course, UUID viewer, List<Activation> visible, Instant since) {
    List<UUID> mine = visible.stream().filter(activation -> activation.owner().equals(viewer))
        .map(activation -> activation.model().credentialId()).distinct().toList();
    return mine.isEmpty() ? Map.of() : activations.lastFailures(course, mine, since);
  }

  /** @param course curso
   * @param use función de la key personal
   * @param deploymentId modelo de una de las keys personales del docente
   * @param actor docente
   * @return la activación como queda; 422 si el modelo no es de chat de una
   *     key propia habilitada, o si la key es de otra organización que el curso */
  public Entry activate(UUID course, PersonalKeyUse use, UUID deploymentId, UUID actor) {
    var candidate = models.candidates(List.of(deploymentId)).stream().findFirst()
        .orElseThrow(() -> new CodedException(CatalogCodes.LLM_DEPLOYMENT_NOT_FOUND, "El modelo no existe",
            Map.of(DEPLOYMENT_ID, deploymentId)));
    if (!actor.equals(candidate.ownerUserId())) {
      throw new CodedException(CatalogCodes.LLM_DEPLOYMENT_FOREIGN_SCOPE,
          "Elegí un modelo de una de tus keys personales", Map.of(DEPLOYMENT_ID, deploymentId));
    }
    if (!organizations.credentialInCourseOrganization(candidate.credentialId(), course)) {
      throw new CodedException(CatalogCodes.LLM_DEPLOYMENT_FOREIGN_SCOPE,
          "Tu key no pertenece a la organización de este curso", Map.of(DEPLOYMENT_ID, deploymentId));
    }
    if (!candidate.usable() || !providers.isInstalled(candidate.providerKey())) {
      throw new CodedException(CatalogCodes.LLM_DEPLOYMENT_DISABLED, "El modelo no está habilitado",
          Map.of(DEPLOYMENT_ID, deploymentId));
    }
    if (DecisionModels.isDecision(candidate.modelId())) {
      if (use != PersonalKeyUse.MODERATOR) {
        throw new CodedException(CatalogCodes.LLM_DEPLOYMENT_KIND_MISMATCH,
            "La key personal solo admite Jev en el clasificador del tutor",
            Map.of(FUNCTION, use.name(), "expectedKind", "chat"));
      }
    } else {
      if (EMBEDDING.equals(candidate.kind()) || MODERATION.equals(candidate.kind())
          || DecisionModels.KIND.equals(candidate.kind())) {
        throw new CodedException(CatalogCodes.LLM_DEPLOYMENT_KIND_MISMATCH,
            "Esta función necesita un modelo de chat", Map.of(FUNCTION, use.name(), "expectedKind", "chat"));
      }
      if (use == PersonalKeyUse.EVALUATOR) {
        requireCalibratedModel(course, deploymentId, use);
      } else if (!RecommendedModels.admits(candidate.modelId(), use.function())) {
        throw new CodedException(CatalogCodes.LLM_DEPLOYMENT_KIND_MISMATCH,
            "Para esta función la key personal solo admite los modelos recomendados",
            Map.of(FUNCTION, use.name(), "recommended", RecommendedModels.recommendedFor(use.function())));
      }
    }
    activations.put(actor, course, use, deploymentId);
    return activations.find(course, use, actor).map(activation -> entry(activation, actor))
        .orElseThrow(() -> new IllegalStateException("La activación no quedó guardada"));
  }

  /** @param course curso
   * @param use función de la key personal; un uso por curso (el tutor...)
   *     lo saca cualquier docente con escritura en el curso
   * @param actor docente
   * @return si había una activación */
  public boolean deactivate(UUID course, PersonalKeyUse use, UUID actor) {
    return activations.delete(course, use, actor);
  }

  private Entry entry(Activation activation, UUID viewer) {
    boolean mine = activation.owner().equals(viewer);
    Instant lastFailure = mine ? activations.lastFailure(activation.course(),
        activation.model().credentialId(), clock.instant().minus(FAILURE_WINDOW)).orElse(null) : null;
    return entry(activation, viewer, lastFailure);
  }

  private Entry entry(Activation activation, UUID viewer, Instant lastFailure) {
    boolean mine = activation.owner().equals(viewer);
    var model = activation.model();
    var suspension = activation.usable() && availability != null
        ? availability.suspensionOf(model.credentialId()).orElse(null) : null;
    String status = !activation.usable() ? "UNAVAILABLE" : suspension != null ? "SUSPENDED" : "ACTIVE";
    return new Entry(activation.use(), activation.owner(), mine, status,
        mine ? new KeyModel(model.deployment().id(), model.deployment().modelId(), model.credentialId(),
            model.credentialName()) : null,
        mine ? lastFailure : null, activation.updatedAt(), mine && suspension != null ? suspension : null);
  }

  /** La key y el modelo con los que "Probar" reabre una key. Solo el dueño.
   * @param course curso
   * @param use función de la key personal
   * @param actor docente
   * @return la key y el modelo de su activación
   * @throws CodedException si no tiene esa key activada en el curso */
  public ProbeTarget probeTarget(UUID course, PersonalKeyUse use, UUID actor) {
    var activation = activations.find(course, use, actor).filter(Activation::usable)
        .filter(found -> actor.equals(found.owner()))
        .orElseThrow(() -> new CodedException(CatalogCodes.LLM_DEPLOYMENT_NOT_FOUND,
            "No tenés una key tuya activada para esta función en el curso", Map.of("function", use.name())));
    return new ProbeTarget(activation.model().credentialId(), activation.model().deployment().modelId());
  }

  // Los evaluadores solo admiten el modelo que ya calibró la administración.
  private void requireCalibratedModel(UUID course, UUID deploymentId, PersonalKeyUse use) {
    if (equivalence == null || !equivalence.sameAsActive(course, deploymentId)) {
      throw new CodedException(CatalogCodes.LLM_DEPLOYMENT_KIND_MISMATCH,
          "El evaluador solo admite el mismo modelo que ya calibró la administración para el curso",
          Map.of(FUNCTION, use.name(), "recommended",
              equivalence == null ? List.of() : equivalence.activeModelId(course).stream().toList()));
    }
  }

  /** @param course curso
   * @param use función de la key personal
   * @param actor docente
   * @return su activación como queda, con el estado actual; vacío si dejó de
   *     existir mientras se la probaba */
  public Optional<Entry> entryOf(UUID course, PersonalKeyUse use, UUID actor) {
    return activations.find(course, use, actor).map(found -> entry(found, actor));
  }

  /** @param credentialId key personal
   * @param modelId modelo con el que se la prueba */
  public record ProbeTarget(UUID credentialId, String modelId) { }

  // Una activación vista por un docente: status UNAVAILABLE si su key o su
  // modelo ya no se pueden usar, SUSPENDED si la plataforma la cortó (saldo
  // agotado o fallas seguidas); el modelo, la última falla (24 h) y el motivo
  // de la suspensión, solo para su dueño.
  public record Entry(PersonalKeyUse use, UUID owner, boolean mine, String status, KeyModel model,
      Instant lastFailureAt, Instant updatedAt,
      CredentialEconomicAvailabilityPort.Suspension suspension) { }

  /** @param deploymentId modelo
   * @param modelId id del modelo en el proveedor
   * @param credentialId key personal
   * @param credentialName nombre de la key */
  public record KeyModel(UUID deploymentId, String modelId, UUID credentialId, String credentialName) { }
}
