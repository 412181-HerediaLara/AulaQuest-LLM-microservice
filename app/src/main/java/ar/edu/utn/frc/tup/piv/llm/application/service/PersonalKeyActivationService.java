package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyActivationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyActivationPort.Activation;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderAvailabilityPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.RecommendedModels;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** "Tu key en este curso" (decisión del 2026-10-21): el docente activa el modelo
 * de una de sus keys personales para el generador (solo sus pedidos) o para el
 * tutor de los alumnos del curso (uno por curso). Nadie más ve los datos de su
 * key: a los otros docentes solo se les dice de quién es el tutor. */
@Service
public class PersonalKeyActivationService {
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
  /** Reloj de la ventana de fallas. */
  private final Clock clock;

  /** @param activationsParam activaciones por curso
   * @param modelsParam modelos con su key
   * @param providersParam protocolos instalados
   * @param clockParam reloj */
  public PersonalKeyActivationService(PersonalKeyActivationPort activationsParam,
      CourseModelAssignmentPort modelsParam, ProviderAvailabilityPort providersParam, Clock clockParam) {
    this.activations = activationsParam;
    this.models = modelsParam;
    this.providers = providersParam;
    this.clock = clockParam;
  }

  /** @param course curso
   * @param viewer docente que mira
   * @return su activación del generador y las de los demás usos del curso, en
   *     el orden de {@link PersonalKeyUse} */
  public List<Entry> view(UUID course, UUID viewer) {
    return java.util.Arrays.stream(PersonalKeyUse.values())
        .filter(use -> viewer != null || use.sharedByCourse())
        .map(use -> activations.find(course, use, viewer)).flatMap(java.util.Optional::stream)
        .map(activation -> entry(activation, viewer)).toList();
  }

  /** @param course curso
   * @param use función de la key personal
   * @param deploymentId modelo de una de las keys personales del docente
   * @param actor docente
   * @return la activación como queda; 422 si el modelo no es de chat de una
   *     key propia habilitada */
  public Entry activate(UUID course, PersonalKeyUse use, UUID deploymentId, UUID actor) {
    var candidate = models.candidates(List.of(deploymentId)).stream().findFirst()
        .orElseThrow(() -> new CodedException(CatalogCodes.LLM_DEPLOYMENT_NOT_FOUND, "El modelo no existe",
            Map.of(DEPLOYMENT_ID, deploymentId)));
    if (!actor.equals(candidate.ownerUserId())) {
      throw new CodedException(CatalogCodes.LLM_DEPLOYMENT_FOREIGN_SCOPE,
          "Elegí un modelo de una de tus keys personales", Map.of(DEPLOYMENT_ID, deploymentId));
    }
    if (!candidate.usable() || !providers.isInstalled(candidate.providerKey())) {
      throw new CodedException(CatalogCodes.LLM_DEPLOYMENT_DISABLED, "El modelo no está habilitado",
          Map.of(DEPLOYMENT_ID, deploymentId));
    }
    if (EMBEDDING.equals(candidate.kind()) || MODERATION.equals(candidate.kind())) {
      throw new CodedException(CatalogCodes.LLM_DEPLOYMENT_KIND_MISMATCH,
          "Esta función necesita un modelo de chat", Map.of("function", use.name(), "expectedKind", "chat"));
    }
    if (!RecommendedModels.admits(candidate.modelId(), use.function())) {
      throw new CodedException(CatalogCodes.LLM_DEPLOYMENT_KIND_MISMATCH,
          "Para esta función la key personal solo admite los modelos recomendados",
          Map.of("function", use.name(), "recommended", RecommendedModels.recommendedFor(use.function())));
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
    var model = activation.model();
    Instant lastFailure = mine ? activations.lastFailure(activation.course(), model.credentialId(),
        clock.instant().minus(FAILURE_WINDOW)).orElse(null) : null;
    return new Entry(activation.use(), activation.owner(), mine, activation.usable() ? "ACTIVE" : "UNAVAILABLE",
        mine ? new KeyModel(model.deployment().id(), model.deployment().modelId(), model.credentialId(),
            model.credentialName()) : null,
        lastFailure, activation.updatedAt());
  }

  // Una activación vista por un docente: status UNAVAILABLE si su key o su
  // modelo ya no se pueden usar; el modelo y la última falla (24 h), solo para
  // su dueño.
  public record Entry(PersonalKeyUse use, UUID owner, boolean mine, String status, KeyModel model,
      Instant lastFailureAt, Instant updatedAt) { }

  /** @param deploymentId modelo
   * @param modelId id del modelo en el proveedor
   * @param credentialId key personal
   * @param credentialName nombre de la key */
  public record KeyModel(UUID deploymentId, String modelId, UUID credentialId, String credentialName) { }
}
