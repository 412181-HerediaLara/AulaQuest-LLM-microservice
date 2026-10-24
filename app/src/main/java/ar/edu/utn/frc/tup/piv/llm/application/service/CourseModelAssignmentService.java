package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseModelAssignmentPort.Assignment;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseModelAssignmentPort.Candidate;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderAvailabilityPort;
import ar.edu.utn.frc.tup.piv.llm.application.worker.RecalibrationScheduler;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.FunctionModelNotAssignedException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

/** Modelos por función de un curso (ADR-027 §4): Tutor, Moderador, Evaluador,
 * Embeddings, Evaluador de prácticos, Copiloto de autoría y Corrector de
 * preguntas abiertas. Sin personalizar, rige la global. */
@Service
public class CourseModelAssignmentService {
  /** Funciones que un curso puede personalizar: todas las asignables salvo la
   * moderación social, que es de toda la plataforma. */
  static final List<ModelFunction> COURSE_FUNCTIONS = List.of(ModelFunction.TUTOR, ModelFunction.MODERATOR,
      ModelFunction.EVALUATOR, ModelFunction.EMBEDDING, ModelFunction.PRACTICAL_GRADER,
      ModelFunction.AUTHORING, ModelFunction.OPEN_ANSWER_GRADER, ModelFunction.GENERATOR,
      ModelFunction.AGENT);

  /** Param con el modelo que originó la falla. */
  private static final String DEPLOYMENT_ID = "deploymentId";

  /** Param con la función afectada. */
  private static final String FUNCTION = "function";

  /** Tipo de los modelos de embeddings. */
  private static final String EMBEDDING_KIND = "embedding";

  /** Campo del pedido con el modelo principal. */
  private static final String PRINCIPAL_FIELD = "principal_model_deployment_id";

  /** Estado de una asignación que ya rige. */
  private static final String ACTIVE = "ACTIVE";

  /** Asignaciones por curso. */
  private final CourseModelAssignmentPort courses;

  /** Configuración global, para mostrar lo que hereda el curso. */
  private final ModelCandidateChainPort globalChains;

  /** Proveedores instalados: lo mismo que exige la asignación global (HU 10113). */
  private final ProviderAvailabilityPort providers;

  /** Encola la recalibración del curso cuando vuelve al evaluador global; nulo
   * en tests. */
  private final RecalibrationScheduler.RecalibrationTrigger recalibration;

  /** @param coursesParam asignaciones por curso
   * @param globalChainsParam cadenas globales
   * @param providersParam proveedores instalados */
  public CourseModelAssignmentService(
      CourseModelAssignmentPort coursesParam, ModelCandidateChainPort globalChainsParam,
      ProviderAvailabilityPort providersParam) {
    this(coursesParam, globalChainsParam, providersParam, null);
  }

  /** @param coursesParam asignaciones por curso
   * @param globalChainsParam cadenas globales
   * @param providersParam proveedores instalados
   * @param recalibrationParam recalibración al volver al evaluador global */
  @org.springframework.beans.factory.annotation.Autowired
  public CourseModelAssignmentService(
      CourseModelAssignmentPort coursesParam, ModelCandidateChainPort globalChainsParam,
      ProviderAvailabilityPort providersParam, RecalibrationScheduler.RecalibrationTrigger recalibrationParam) {
    this.courses = coursesParam;
    this.globalChains = globalChainsParam;
    this.providers = providersParam;
    this.recalibration = recalibrationParam;
  }

  /** @param course curso
   * @return cada función con el modelo que rige y si es del curso o global */
  public List<FunctionView> list(UUID course) {
    List<FunctionView> views = new ArrayList<>();
    for (ModelFunction function : COURSE_FUNCTIONS) {
      var own = courses.find(course, key(function));
      if (own.isPresent()) {
        var assignment = own.get();
        views.add(new FunctionView(function, "COURSE", assignment.principal(), assignment.backups(),
            assignment.activationState(), null, new Assigned(assignment.assignedBy(), assignment.assignedAt())));
      } else {
        views.add(inheritedForCourse(course, function));
      }
    }
    return views;
  }

  // El agente hereda del Tutor: curso -> global -> Tutor del curso -> Tutor global.
  private FunctionView inheritedForCourse(UUID course, ModelFunction function) {
    if (function != ModelFunction.AGENT) {
      return global(function);
    }
    var globalAgent = loadGlobal(ModelFunction.AGENT, null);
    if (globalAgent.principal() != null) {
      return globalAgent;
    }
    var courseTutor = courses.find(course, key(ModelFunction.TUTOR));
    if (courseTutor.isPresent()) {
      var tutor = courseTutor.get();
      return new FunctionView(function, "COURSE", tutor.principal(), List.of(),
          tutor.activationState(), "TUTOR", null);
    }
    var globalTutor = loadGlobal(ModelFunction.TUTOR, null);
    return new FunctionView(function, globalTutor.source(), globalTutor.principal(), List.of(),
        globalTutor.activationState(), globalTutor.principal() == null ? null : "TUTOR", null);
  }

  /** Personaliza la función; solo el Evaluador espera la calibración.
   * @param course curso
   * @param function función a personalizar
   * @param requested principal primero y después los respaldos (solo Tutor)
   * @param actor usuario que la cambia
   * @return la función como queda */
  public FunctionView assign(UUID course, ModelFunction function, List<UUID> requested, UUID actor) {
    if (requested == null || requested.isEmpty()) {
      throw principalRequired();
    }
    UUID principal = requested.getFirst();
    List<UUID> chain = validateShape(function, principal, requested.subList(1, requested.size()));
    Map<UUID, Candidate> found = courses.candidates(chain).stream()
        .collect(Collectors.toMap(Candidate::id, Function.identity()));
    var credentials = new HashSet<UUID>();
    for (UUID id : chain) {
      Candidate candidate = found.get(id);
      if (candidate == null) {
        throw new CodedException(CatalogCodes.LLM_DEPLOYMENT_NOT_FOUND, "El modelo no existe",
            Map.of(DEPLOYMENT_ID, id));
      }
      validateCandidate(course, function, candidate);
      requireSystemKey(candidate);
      if (!credentials.add(candidate.credentialId())) {
        throw new CodedException(CatalogCodes.LLM_CHAIN_PROVIDERS_NOT_DISTINCT,
            "Los candidatos TUTOR deben usar providers distintos");
      }
    }
    String state = function == ModelFunction.EVALUATOR ? "PENDING_CALIBRATION" : ACTIVE;
    var assignment = new Assignment(principal, chain.subList(1, chain.size()), state);
    courses.replace(course, key(function), assignment, actor);
    return new FunctionView(function, "COURSE", principal, assignment.backups(), state,
        new Assigned(actor, java.time.Instant.now()));
  }

  /** "Volver a la configuración global".
   * @param course curso
   * @param function función
   * @return la función como queda (global) */
  public FunctionView reset(UUID course, ModelFunction function) {
    requireCourseFunction(function);
    boolean hadOwn = courses.delete(course, key(function));
    var global = global(function);
    // Decisión del 16/10: la calibración del curso se hizo con su evaluador; al
    // volver al global hay que recalibrar con ese modelo (misma rúbrica y
    // golden set, motivo MODEL_CHANGED).
    if (hadOwn && function == ModelFunction.EVALUATOR && recalibration != null && global.principal() != null) {
      recalibration.enqueueForCourseModelChange(course, global.principal());
    }
    return global;
  }

  /** @return qué cursos personalizan cada función (indicador de Modelos LLM) */
  public List<CourseOverride> overrides() {
    return courses.overrides().stream()
        .map(o -> new CourseOverride(o.function(), o.courseCohortId(), o.activationState())).toList();
  }

  private static List<UUID> validateShape(ModelFunction function, UUID principal, List<UUID> backups) {
    requireCourseFunction(function);
    if (principal == null) {
      throw principalRequired();
    }
    if (!function.supportsBackups() && !backups.isEmpty()) {
      throw new CodedException(CatalogCodes.LLM_CHAIN_FUNCTION_NOT_SUPPORTED, "Solo el tutor admite respaldos",
          Map.of(FUNCTION, function.name()));
    }
    if (backups.size() > function.maxBackups() || backups.stream().anyMatch(Objects::isNull)) {
      throw new CodedException(CatalogCodes.LLM_CHAIN_SIZE_INVALID,
          "La función admite hasta " + function.maxBackups() + " respaldos",
          Map.of("max", function.maxBackups()));
    }
    List<UUID> chain = new ArrayList<>();
    chain.add(principal);
    chain.addAll(backups);
    if (new HashSet<>(chain).size() != chain.size()) {
      throw new CodedException(CatalogCodes.LLM_CHAIN_DUPLICATE,
          "El principal y los respaldos tienen que ser modelos distintos");
    }
    return chain;
  }

  private void validateCandidate(UUID course, ModelFunction function, Candidate candidate) {
    if (!candidate.usable()) {
      throw new CodedException(CatalogCodes.LLM_DEPLOYMENT_DISABLED, "El modelo no está habilitado",
          Map.of(DEPLOYMENT_ID, candidate.id()));
    }
    if (!providers.isInstalled(candidate.providerKey())) {
      throw new CodedException(CatalogCodes.LLM_PROVIDER_NOT_INSTALLED,
          "El proveedor del modelo no está instalado", Map.of("providerKey", candidate.providerKey()));
    }
    if (candidate.courseCohortId() != null && !candidate.courseCohortId().equals(course)) {
      throw foreignScope("El modelo es de otro curso", candidate);
    }
    boolean embedding = EMBEDDING_KIND.equals(candidate.kind());
    if (function == ModelFunction.EMBEDDING && !embedding) {
      throw kindMismatch("Embeddings solo admite modelos de embeddings", function, EMBEDDING_KIND);
    }
    // Un clasificador de moderación no responde como chat.
    if (function != ModelFunction.EMBEDDING && (embedding || "moderation".equals(candidate.kind()))) {
      throw kindMismatch("Esta función necesita un modelo de chat", function, "chat");
    }
  }

  // Decisión del 2026-10-21: las funciones del curso (tutor, moderador,
  // evaluador, embeddings) usan la key del sistema. La key personal del docente
  // se activa aparte, en /personal-keys, y solo para el generador y el tutor.
  private static void requireSystemKey(Candidate candidate) {
    if (candidate.ownerUserId() != null) {
      throw new CodedException(CatalogCodes.LLM_PERSONAL_KEY_NOT_ALLOWED,
          "Las funciones del curso usan la IA de la plataforma: la key personal"
              + " se activa en \"Tu key en este curso\"");
    }
  }

  private static CodedException foreignScope(String detail, Candidate candidate) {
    return new CodedException(CatalogCodes.LLM_DEPLOYMENT_FOREIGN_SCOPE, detail,
        Map.of(DEPLOYMENT_ID, candidate.id()));
  }

  private static CodedException kindMismatch(String detail, ModelFunction function, String expectedKind) {
    return new CodedException(CatalogCodes.LLM_DEPLOYMENT_KIND_MISMATCH, detail,
        Map.of(FUNCTION, function.name(), "expectedKind", expectedKind));
  }

  private static CodedException principalRequired() {
    return CatalogCodes.unprocessable("Elegí un modelo principal", PRINCIPAL_FIELD,
        CatalogCodes.VALIDATION_REQUIRED, Map.of());
  }

  private static void requireCourseFunction(ModelFunction function) {
    if (!COURSE_FUNCTIONS.contains(function)) {
      throw new CodedException(CatalogCodes.LLM_FUNCTION_NOT_CUSTOMIZABLE,
          "Esa función no se puede personalizar por curso", Map.of(FUNCTION, function.name()));
    }
  }

  private FunctionView global(ModelFunction function) {
    var own = loadGlobal(function, null);
    if (function != ModelFunction.AGENT || own.principal() != null) {
      return own;
    }
    var tutor = loadGlobal(ModelFunction.TUTOR, null);
    return new FunctionView(ModelFunction.AGENT, tutor.source(), tutor.principal(), List.of(),
        tutor.activationState(), tutor.principal() == null ? null : "TUTOR", null);
  }

  private FunctionView loadGlobal(ModelFunction function, String inheritedFrom) {
    try {
      var chain = globalChains.loadRuntime(function);
      if (chain == null) {
        throw new FunctionModelNotAssignedException(function);
      }
      var ids = chain.candidates().stream().map(c -> c.deployment().id()).toList();
      return new FunctionView(function, "GLOBAL", ids.getFirst(), ids.subList(1, ids.size()), ACTIVE,
          inheritedFrom, null);
    } catch (FunctionModelNotAssignedException | IllegalStateException | DataAccessException unassigned) {
      // FunctionModelNotAssignedException es el estado de configuración;
      // IllegalStateException queda por adaptadores sin migrar.
      // DataAccessException se mantiene a propósito: una caída real de
      // base sigue mostrándose como "sin modelo" (deuda fuera de alcance).
      return new FunctionView(function, "GLOBAL", null, List.of(), ACTIVE, inheritedFrom, null);
    }
  }

  private static String key(ModelFunction function) {
    return function.name().toLowerCase(Locale.ROOT);
  }

  /** @param function función
   * @param source {@code COURSE} o {@code GLOBAL}
   * @param principal modelo principal, o {@code null} si la global no tiene
   * @param backups respaldos en orden
   * @param activationState {@code ACTIVE} o {@code PENDING_CALIBRATION}
   * @param inheritedFrom función de la que hereda el modelo, o {@code null}
   * @param assigned quién la asignó en el curso y cuándo, o {@code null} */
  public record FunctionView(
      ModelFunction function, String source, UUID principal, List<UUID> backups, String activationState,
      String inheritedFrom, Assigned assigned) {
    /** Copia defensiva de los respaldos. */
    public FunctionView {
      backups = List.copyOf(backups);
    }

    /** Compatibilidad: sin herencia declarada.
     * @param functionParam función
     * @param sourceParam {@code COURSE} o {@code GLOBAL}
     * @param principalParam modelo principal
     * @param backupsParam respaldos en orden
     * @param activationStateParam {@code ACTIVE} o {@code PENDING_CALIBRATION}
     * @param assignedParam quién la asignó, o {@code null} */
    public FunctionView(ModelFunction functionParam, String sourceParam, UUID principalParam,
        List<UUID> backupsParam, String activationStateParam, Assigned assignedParam) {
      this(functionParam, sourceParam, principalParam, backupsParam, activationStateParam, null, assignedParam);
    }

    /** Sin datos de quién la asignó (configuración global).
     * @param functionParam función
     * @param sourceParam {@code COURSE} o {@code GLOBAL}
     * @param principalParam modelo principal
     * @param backupsParam respaldos en orden
     * @param activationStateParam {@code ACTIVE} o {@code PENDING_CALIBRATION} */
    public FunctionView(ModelFunction functionParam, String sourceParam, UUID principalParam,
        List<UUID> backupsParam, String activationStateParam) {
      this(functionParam, sourceParam, principalParam, backupsParam, activationStateParam, null, null);
    }

    /** @return quién la cambió por última vez en el curso, o {@code null} */
    public UUID assignedBy() {
      return assigned == null ? null : assigned.by();
    }

    /** @return cuándo, o {@code null} */
    public java.time.Instant assignedAt() {
      return assigned == null ? null : assigned.at();
    }
  }

  /** Gana la última asignación: quién la hizo y cuándo (decisión del 16/10).
   * @param by docente o admin que la asignó
   * @param at cuándo */
  public record Assigned(UUID by, java.time.Instant at) { }

  /** @param function función en mayúscula
   * @param courseCohortId curso que la personaliza
   * @param activationState estado de activación */
  public record CourseOverride(String function, UUID courseCohortId, String activationState) { }
}
