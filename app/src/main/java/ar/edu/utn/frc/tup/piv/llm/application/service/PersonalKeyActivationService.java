package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CredentialEconomicAvailabilityPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyActivationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyActivationPort.Activation;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyActivationPort.Settings;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderAvailabilityPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.CredentialEconomicAvailability;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.DecisionModels;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PracticalGraderAllowedModels;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.RecommendedModels;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;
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
  /** Reason of the error of a model outside the list admitted for grading. */
  private static final String REASON_MODEL_NOT_ALLOWED = "model_not_allowed_for_grading";
  /** Tipo de modelo que no responde texto. */
  private static final String EMBEDDING = "embedding";
  /** Clasificador de moderación: tampoco responde texto. */
  private static final String MODERATION = "moderation";
  /** Campo del tope por alumno en los errores. */
  private static final String STUDENT_CAP_USD = "student_cap_usd";
  /** Períodos del tope por alumno. */
  private static final List<String> CAP_PERIODS = List.of("MONTH", "WEEK", "COURSE");
  /** El tope vive en NUMERIC(12,4): menos de 10^8. */
  private static final BigDecimal MAX_CAP = new BigDecimal("100000000");
  /** Motivo de la baja que hace el GESTOR del curso sobre la key de otro. */
  private static final String REASON_MANAGER = "DEACTIVATED_BY_COURSE_MANAGER";
  /** Registro de la prueba de dimensiones. */
  private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(PersonalKeyActivationService.class);
  /** Espera de la prueba de dimensiones del modelo de embeddings. */
  private static final Duration PROBE_TIMEOUT = Duration.ofSeconds(15);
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
  /** Términos de uso de datos que se aceptan al activar. */
  private final PersonalKeyTerms terms;
  /** Reloj de la ventana de fallas. */
  private final Clock clock;
  /** Suspensión de las keys por saldo agotado o fallas seguidas, o {@code null}. */
  private CredentialEconomicAvailability availability;
  /** Mismo modelo que el evaluador activo del curso, o {@code null}. */
  private EvaluatorModelEquivalence equivalence;
  /** Despierta lo que la política retenía en el curso, o {@code null}. */
  private ar.edu.utn.frc.tup.piv.llm.application.worker.AiHoldWakeup holdWakeup;

  /** Models the organization admits for practical grading, or {@code null}. */
  private PracticalGraderAllowedModels graderModels;

  /** Vectorización con la que se prueban las dimensiones, o {@code null}. */
  private EmbeddingInvocationService embeddings;

  /** @param activationsParam activaciones por curso
   * @param modelsParam modelos con su key
   * @param providersParam protocolos instalados
   * @param organizationsParam organización de las keys y de los cursos
   * @param termsParam términos de uso de datos vigentes
   * @param clockParam reloj */
  public PersonalKeyActivationService(PersonalKeyActivationPort activationsParam,
      CourseModelAssignmentPort modelsParam, ProviderAvailabilityPort providersParam,
      PersonalKeyOrganization organizationsParam, PersonalKeyTerms termsParam, Clock clockParam) {
    this.activations = activationsParam;
    this.models = modelsParam;
    this.providers = providersParam;
    this.organizations = organizationsParam;
    this.terms = termsParam;
    this.clock = clockParam;
  }

  /** @param graderModelsParam models the organization admits for practical grading */
  @org.springframework.beans.factory.annotation.Autowired(required = false)
  void setGraderModels(PracticalGraderAllowedModels graderModelsParam) {
    this.graderModels = graderModelsParam;
  }

  /** @param embeddingsParam vectorización, para probar las dimensiones del modelo */
  @org.springframework.beans.factory.annotation.Autowired(required = false)
  void setEmbeddings(EmbeddingInvocationService embeddingsParam) {
    this.embeddings = embeddingsParam;
  }

  /** @param equivalenceParam regla de "mismo modelo" de los evaluadores */
  @org.springframework.beans.factory.annotation.Autowired(required = false)
  void setEquivalence(EvaluatorModelEquivalence equivalenceParam) {
    this.equivalence = equivalenceParam;
  }

  /** @param wakeupParam despierta lo que la política retenía en el curso */
  @org.springframework.beans.factory.annotation.Autowired(required = false)
  void setHoldWakeup(ar.edu.utn.frc.tup.piv.llm.application.worker.AiHoldWakeup wakeupParam) {
    this.holdWakeup = wakeupParam;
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
   * @param options términos, tope por alumno y reemplazo
   * @return la activación; 422 sin términos o modelo; 409 sin confirmar */
  public Entry activate(UUID course, PersonalKeyUse use, UUID deploymentId, UUID actor, Options options) {
    if (!terms.isCurrent(options.acceptTermsVersion())) {
      throw new CodedException(CatalogCodes.LLM_PERSONAL_KEY_TERMS_REQUIRED,
          "Aceptá los términos de uso de datos vigentes para activar tu key",
          Map.of("requiredVersion", terms.current().version()));
    }
    var cap = studentCap(use, options.studentCapUsd(), options.studentCapPeriod());
    requireUsableModel(course, use, deploymentId, actor);
    requireReplaceConfirmation(course, use, actor, options.replace());
    activations.put(actor, course, use, deploymentId, new Settings(cap.usd(), cap.period(),
        terms.current().version(), clock.instant()));
    // Una activación nueva puede dejar servir lo que la política retenía.
    if (holdWakeup != null) {
      holdWakeup.wake(course);
    }
    return activations.find(course, use, actor).map(activation -> entry(activation, actor))
        .orElseThrow(() -> new IllegalStateException("La activación no quedó guardada"));
  }

  private void requireUsableModel(UUID course, PersonalKeyUse use, UUID deploymentId, UUID actor) {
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
    if (use == PersonalKeyUse.EMBEDDING) {
      requireEmbeddingModel(candidate);
      return;
    }
    requireChatModel(course, use, deploymentId, candidate);
  }

  private void requireChatModel(UUID course, PersonalKeyUse use, UUID deploymentId,
      CourseModelAssignmentPort.Candidate candidate) {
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
      if (use == PersonalKeyUse.PRACTICAL_GRADER) {
        requireAllowedForGrading(course, candidate);
      }
    }
  }

  // The organization may list the models it admits for practical grading; without a list any chat model goes.
  private void requireAllowedForGrading(UUID course, CourseModelAssignmentPort.Candidate candidate) {
    if (!gradingAllowed(course, candidate.providerKey(), candidate.modelId())) {
      throw new CodedException(CatalogCodes.LLM_MODEL_NOT_ALLOWED_FOR_GRADING,
          "Este modelo no está habilitado para corregir prácticos en tu organización",
          Map.of("reason", REASON_MODEL_NOT_ALLOWED, DEPLOYMENT_ID, candidate.id()));
    }
  }

  private boolean gradingAllowed(UUID course, String providerKey, String modelId) {
    if (graderModels == null) {
      return true;
    }
    return organizations.organizationOfCourse(course)
        .map(organization -> graderModels.admits(organization, providerKey, modelId)).orElse(true);
  }

  // Embeddings: solo modelos de embedding y con las dimensiones del índice
  // (768), que se comprueban con una llamada de prueba con la key del docente.
  private void requireEmbeddingModel(CourseModelAssignmentPort.Candidate candidate) {
    if (!EMBEDDING.equals(candidate.kind())) {
      throw new CodedException(CatalogCodes.LLM_DEPLOYMENT_KIND_MISMATCH,
          "Esta función necesita un modelo de embeddings", Map.of(FUNCTION, PersonalKeyUse.EMBEDDING.name(),
              "expectedKind", EMBEDDING));
    }
    if (embeddings == null) {
      throw new CodedException(CatalogCodes.LLM_DEPLOYMENT_DISABLED,
          "No se pueden verificar las dimensiones del modelo de embeddings", Map.of(DEPLOYMENT_ID, candidate.id()));
    }
    int dimensions = probe(candidate).orElseThrow(() -> new CodedException(CatalogCodes.LLM_DEPLOYMENT_DISABLED,
        "No se pudo probar el modelo de embeddings con tu key", Map.of(DEPLOYMENT_ID, candidate.id())));
    if (dimensions != EmbeddingInvocationService.EXPECTED_DIMENSIONS) {
      throw new CodedException(CatalogCodes.LLM_DEPLOYMENT_KIND_MISMATCH,
          "El modelo de embeddings tiene que devolver " + EmbeddingInvocationService.EXPECTED_DIMENSIONS
              + " dimensiones, el índice del curso las exige",
          Map.of(FUNCTION, PersonalKeyUse.EMBEDDING.name(), "expectedDimensions",
              EmbeddingInvocationService.EXPECTED_DIMENSIONS, "actualDimensions", dimensions));
    }
  }

  private java.util.OptionalInt probe(CourseModelAssignmentPort.Candidate candidate) {
    try {
      return java.util.OptionalInt.of(embeddings.probeDimensions(new ModelDeploymentSummary(candidate.id(),
          candidate.providerKey(), candidate.modelId(), null, "ACTIVE"), PROBE_TIMEOUT));
    } catch (RuntimeException failure) {
      LOG.warn("Prueba de dimensiones del modelo {} fallida: {}", candidate.id(), failure.getClass().getSimpleName());
      return java.util.OptionalInt.empty();
    }
  }

  // Un uso por curso de otro docente solo se reemplaza si lo confirmó.
  private void requireReplaceConfirmation(UUID course, PersonalKeyUse use, UUID actor, boolean replace) {
    if (!use.sharedByCourse() || replace) {
      return;
    }
    activations.find(course, use, null).filter(held -> !held.owner().equals(actor)).ifPresent(held -> {
      throw new CodedException(CatalogCodes.LLM_PERSONAL_KEY_REPLACE_CONFIRMATION_REQUIRED,
          "Otro docente ya tiene activada su key para esta función: confirmá el reemplazo",
          Map.of(FUNCTION, use.name(), "ownerUserId", held.owner()));
    });
  }

  // Tope por alumno: valor y período van juntos; sin valor no hay tope. Solo
  // tiene sentido en lo que ven los alumnos.
  private static Cap studentCap(PersonalKeyUse use, BigDecimal usd, String period) {
    if (usd == null) {
      return new Cap(null, null);
    }
    if (!use.visibleToStudents()) {
      throw CatalogCodes.unprocessable("Esta función no tiene tope por alumno", STUDENT_CAP_USD,
          CatalogCodes.VALIDATION_INVALID_VALUE, Map.of(FUNCTION, use.wire()));
    }
    if (usd.signum() < 0 || usd.compareTo(MAX_CAP) >= 0) {
      throw CatalogCodes.unprocessable("El tope por alumno no es válido", STUDENT_CAP_USD,
          CatalogCodes.VALIDATION_OUT_OF_RANGE, Map.of("min", 0, "max", MAX_CAP));
    }
    if (period == null || period.isBlank()) {
      throw CatalogCodes.unprocessable("Falta el período del tope por alumno", "student_cap_period",
          CatalogCodes.VALIDATION_REQUIRED, Map.of("allowed", CAP_PERIODS));
    }
    if (!CAP_PERIODS.contains(period.trim())) {
      throw CatalogCodes.unprocessable("El período del tope por alumno no es válido", "student_cap_period",
          CatalogCodes.VALIDATION_INVALID_VALUE, Map.of("allowed", CAP_PERIODS));
    }
    return new Cap(usd, period.trim());
  }

  // Cambia el tope por alumno de mi activación; nulo lo quita.
  /** @param course curso
   * @param use función de la key personal
   * @param actor docente; tiene que ser el dueño
   * @param capUsd tope nuevo en USD, o {@code null} para quitarlo
   * @param capPeriod MONTH, WEEK o COURSE
   * @return la activación; 403 si es de otro; 422 sin activación o tope inválido */
  public Entry updateStudentCap(UUID course, PersonalKeyUse use, UUID actor, BigDecimal capUsd, String capPeriod) {
    var cap = studentCap(use, capUsd, capPeriod);
    var held = activations.find(course, use, actor).orElseThrow(() -> new CodedException(
        CatalogCodes.LLM_DEPLOYMENT_NOT_FOUND, "No hay una key activada para esta función en el curso",
        Map.of(FUNCTION, use.name())));
    if (!held.owner().equals(actor)) {
      throw new CodedException(CatalogCodes.FORBIDDEN, "Solo el dueño de la activación cambia su tope por alumno",
          Map.of(FUNCTION, use.name()));
    }
    activations.updateStudentCap(course, use, actor, cap.usd(), cap.period());
    return entryOf(course, use, actor).orElseThrow(() -> new IllegalStateException("La activación no quedó guardada"));
  }

  // Baja lógica: la hace su dueño o el GESTOR del curso. En el generador (uno
  // por docente) cada uno desactiva solo la suya.
  /** @param course curso
   * @param use función de la key personal
   * @param actor docente que desactiva
   * @param courseManager si el actor es GESTOR; solo se consulta si es de otro
   * @return si había una activación; 403 si es de otro y el actor no es GESTOR */
  public boolean deactivate(UUID course, PersonalKeyUse use, UUID actor, BooleanSupplier courseManager) {
    var held = activations.find(course, use, actor);
    if (held.isEmpty()) {
      return false;
    }
    if (held.get().owner().equals(actor)) {
      return activations.delete(course, use, actor);
    }
    if (!courseManager.getAsBoolean()) {
      throw new CodedException(CatalogCodes.LLM_PERSONAL_KEY_DEACTIVATION_FORBIDDEN,
          "Solo el dueño de la key o el GESTOR del curso la desactivan", Map.of(FUNCTION, use.name()));
    }
    return activations.deactivateAs(course, use, held.get().owner(), actor, REASON_MANAGER).isPresent();
  }

  // Baja lógica hecha por el ADMIN de la organización del curso.
  /** @param course curso
   * @param use función de la key personal
   * @param owner dueño; obligatorio en el generador, ignorado en los demás
   * @param actor ADMIN
   * @param reason motivo, guardado en la baja
   * @return la baja; 422 si falta el dueño del generador o no hay activación */
  public PersonalKeyActivationPort.Deactivated adminDeactivate(UUID course, PersonalKeyUse use, UUID owner,
      UUID actor, String reason) {
    if (!use.sharedByCourse() && owner == null) {
      throw CatalogCodes.unprocessable("Falta el docente dueño de la activación del generador", "owner_user_id",
          CatalogCodes.VALIDATION_REQUIRED, Map.of());
    }
    return activations.deactivateAs(course, use, owner, actor, reason).orElseThrow(() -> new CodedException(
        CatalogCodes.LLM_DEPLOYMENT_NOT_FOUND, "No hay una key activada para esta función en el curso",
        Map.of(FUNCTION, use.name())));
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
        mine ? lastFailure : null, activation.updatedAt(), mine && suspension != null ? suspension : null,
        mine ? activation.settings() : null, allowedFor(activation, mine));
  }

  // Only the practical grader has a list of admitted models; null elsewhere.
  private Boolean allowedFor(Activation activation, boolean mine) {
    if (!mine || activation.use() != PersonalKeyUse.PRACTICAL_GRADER) {
      return null;
    }
    var deployment = activation.model().deployment();
    return gradingAllowed(activation.course(), deployment.provider(), deployment.modelId());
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

  /** Lo que el docente envía al activar.
   * @param acceptTermsVersion versión de los términos que acepta
   * @param studentCapUsd tope por alumno en USD, o {@code null}
   * @param studentCapPeriod MONTH, WEEK o COURSE
   * @param replace confirma reemplazar la activación vigente de otro docente */
  public record Options(String acceptTermsVersion, BigDecimal studentCapUsd, String studentCapPeriod,
      boolean replace) {
    /** @param version términos aceptados
     * @return solo con la aceptación, sin tope ni reemplazo */
    public static Options accepting(String version) {
      return new Options(version, null, null, false);
    }
  }

  private record Cap(BigDecimal usd, String period) { }

  /** @param credentialId key personal
   * @param modelId modelo con el que se la prueba */
  public record ProbeTarget(UUID credentialId, String modelId) { }

  // Una activación vista por un docente: status UNAVAILABLE si su key o su
  // modelo ya no se pueden usar, SUSPENDED si la plataforma la cortó (saldo
  // agotado o fallas seguidas); el modelo, la última falla (24 h) y el motivo
  // de la suspensión, los términos y el tope por alumno, solo para su dueño.
  public record Entry(PersonalKeyUse use, UUID owner, boolean mine, String status, KeyModel model,
      Instant lastFailureAt, Instant updatedAt,
      CredentialEconomicAvailabilityPort.Suspension suspension, Settings settings, Boolean allowed) {
    /** Entry without the list of admitted models ({@code allowed} is not applicable).
     * @param use function of the personal key
     * @param owner teacher who activated it
     * @param mine whether the viewer owns it
     * @param status ACTIVE, SUSPENDED or UNAVAILABLE
     * @param model model and key, owner only
     * @param lastFailureAt last failure, owner only
     * @param updatedAt when it was activated
     * @param suspension reason of the suspension, owner only
     * @param settings terms and student cap, owner only */
    public Entry(PersonalKeyUse use, UUID owner, boolean mine, String status, KeyModel model,
        Instant lastFailureAt, Instant updatedAt, CredentialEconomicAvailabilityPort.Suspension suspension,
        Settings settings) {
      this(use, owner, mine, status, model, lastFailureAt, updatedAt, suspension, settings, null);
    }
  }

  /** @param deploymentId modelo
   * @param modelId id del modelo en el proveedor
   * @param credentialId key personal
   * @param credentialName nombre de la key */
  public record KeyModel(UUID deploymentId, String modelId, UUID credentialId, String credentialName) { }
}
