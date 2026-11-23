package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.FunctionModelConfiguration;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiFunctionsReadPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FallbackSpendPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyActivationService.Entry;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver.Decision;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver.PendingChange;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionPolicyContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionAvailabilityPolicy;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/** Panel de funciones de IA de un curso para el docente (solo lectura, sin
 * llamadas a IA): estado efectivo según el resolver único, cambio programado,
 * respaldo con su saldo y la activación del propio docente. No expone datos de
 * alumnos ni las keys de otros docentes. */
@Service
public class CourseAiFunctionsService {
  /** Resolver con la key personal y la política de la organización. */
  private final FunctionAvailabilityResolver resolver;
  /** Política por organización y función, y su ledger. */
  private final FunctionPolicyContext policies;
  /** Modelo asignado por función, global o del curso. */
  private final FunctionModelAssignmentPort configs;
  /** Cadena del tutor. */
  private final ModelCandidateChainPort chains;
  /** Saldo del respaldo en el período. */
  private final FallbackSpendPort spend;
  /** Activaciones, para el estado de la key del docente. */
  private final PersonalKeyActivationService activations;
  /** Términos, tope por alumno y modelo del índice RAG. */
  private final CourseAiFunctionsReadPort reads;
  /** Modelo del evaluador activo del curso. */
  private EvaluatorModelEquivalence equivalence;
  /** Capa de Cursos ({@code ai_enabled}, con caché); o {@code null}. */
  private CourseAiGuard courseAi;
  /** Embeddings en proceso, que el guard deja correr en un curso sin IA. */
  private InProcessEmbeddings inProcessEmbeddings;

  /** @param routingParam key personal por curso, con la política y el ledger
   * @param configsParam modelo asignado por función
   * @param chainsParam cadena del tutor
   * @param spendParam ledger del respaldo
   * @param activationsParam activaciones de la key personal
   * @param readsParam lecturas del panel */
  public CourseAiFunctionsService(PersonalKeyRouting routingParam,
      FunctionModelAssignmentPort configsParam, ModelCandidateChainPort chainsParam, FallbackSpendPort spendParam,
      PersonalKeyActivationService activationsParam, CourseAiFunctionsReadPort readsParam) {
    this.resolver = new FunctionAvailabilityResolver(routingParam);
    this.policies = Objects.requireNonNull(routingParam.policies(), "policies");
    this.configs = configsParam;
    this.chains = chainsParam;
    this.spend = spendParam;
    this.activations = activationsParam;
    this.reads = readsParam;
  }

  /** @param equivalenceParam modelo del evaluador activo del curso */
  @Autowired(required = false)
  void setEquivalence(EvaluatorModelEquivalence equivalenceParam) {
    this.equivalence = equivalenceParam;
  }

  /** @param courseAiParam la misma guarda que corta la llamada real cuando
   *     Cursos tiene la IA apagada */
  @Autowired(required = false)
  void setCourseAi(CourseAiGuard courseAiParam) {
    this.courseAi = courseAiParam;
  }

  /** @param inProcessEmbeddingsParam detector de embeddings locales del curso */
  @Autowired(required = false)
  void setInProcessEmbeddings(InProcessEmbeddings inProcessEmbeddingsParam) {
    this.inProcessEmbeddings = inProcessEmbeddingsParam;
  }

  /** @param course curso
   * @param viewer docente que mira
   * @return una entrada por función (nunca la moderación social) */
  public List<FunctionState> view(UUID course, UUID viewer) {
    var organization = policies.organizationOf(course).orElse(null);
    Map<PersonalKeyUse, Entry> mine = activations.view(course, viewer).stream().filter(Entry::mine)
        .collect(Collectors.toMap(Entry::use, Function.identity(), (first, second) -> first));
    var terms = reads.termsOf(course, viewer);
    boolean courseAiOff = courseAiOff(course);
    return Arrays.stream(ModelFunction.values()).filter(function -> !function.name().startsWith("SOCIAL_MODERATION"))
        .map(function -> state(course, viewer, organization, function, mine, terms, courseAiOff)).toList();
  }

  // Una sola lectura por panel (la de la guarda, con su caché). Solo NO_AI
  // apaga: si Cursos no responde (UNKNOWN) el panel no inventa un apagado.
  private boolean courseAiOff(UUID course) {
    return courseAi != null && courseAi.modeOf(course) == CourseAiMode.NO_AI;
  }

  // Lo que la guarda corta en un curso sin IA: todo menos los embeddings en
  // proceso, que no gastan y el RAG sigue usando.
  private boolean blockedByCourse(UUID course, ModelFunction function) {
    return function != ModelFunction.EMBEDDING
        || inProcessEmbeddings == null || !inProcessEmbeddings.forCourse(course);
  }

  private FunctionState state(UUID course, UUID viewer, UUID organization, ModelFunction function,
      Map<PersonalKeyUse, Entry> mine, Map<PersonalKeyUse, CourseAiFunctionsReadPort.Terms> terms,
      boolean courseAiOff) {
    var use = useOf(function);
    var attribution = new AiCallAttribution(use == null ? AiCallDomain.PLATFORM : use.domain(), course, viewer);
    Decision decision = AiCallScope.with(attribution, () -> resolver.decide(query(function, use, course)));
    var pending = decision.pending().map(CourseAiFunctionsService::pending).orElse(null);
    boolean blocked = courseAiOff && blockedByCourse(course, function);
    var status = blocked
        ? FunctionAvailabilityResolver.Status.UNAVAILABLE : decision.status();
    return new FunctionState(function, status.name(), blocked ? "COURSE_AI_DISABLED" : null,
        decision.effectiveMode().name(), pending,
        fallback(course, organization, function), use == null ? null : activation(mine.get(use), terms.get(use)),
        function == ModelFunction.EMBEDDING ? reads.ragIndexModel(course).orElse(null) : null,
        function == ModelFunction.EVALUATOR ? calibrated(course) : null);
  }

  private String calibrated(UUID course) {
    return equivalence == null ? null : equivalence.activeModelId(course).orElse(null);
  }

  // Un uso por función; el embedding aún no admite key personal.
  private static PersonalKeyUse useOf(ModelFunction function) {
    return Arrays.stream(PersonalKeyUse.values()).filter(use -> use.function() == function).findFirst()
        .orElse(null);
  }

  // El tutor decide por su cadena; las demás, por su modelo asignado.
  private FunctionAvailabilityResolver.Query query(ModelFunction function, PersonalKeyUse use, UUID course) {
    if (function.tutorProfile()) {
      return FunctionAvailabilityResolver.chainQuery(function, use, () -> tutorChain(function, course));
    }
    return FunctionAvailabilityResolver.query(function, use, () -> configFor(function, course));
  }

  private ModelCandidateChainPort.RuntimeChain tutorChain(ModelFunction function, UUID course) {
    var courseChain = chains.loadRuntime(function, course);
    return courseChain != null ? courseChain : chains.loadRuntime(function);
  }

  private Optional<FunctionModelConfiguration> configFor(ModelFunction function, UUID course) {
    return configs.findConfiguration(function, course).or(() -> configs.findConfiguration(function));
  }

  private Fallback fallback(UUID course, UUID organization, ModelFunction function) {
    FunctionAvailabilityPolicy policy = policies.policy(organization, course, function).inForceAt(policies.now());
    BigDecimal remaining = organization == null || policy.fallbackCapUsd() == null ? null
        : spend.available(policies.spendKey(organization, course, policy), policy.fallbackCapUsd());
    return new Fallback(policy.fallbackToOrganization(), policy.fallbackCapUsd(),
        policy.fallbackCapPeriod() == null ? null : policy.fallbackCapPeriod().name(), remaining);
  }

  private static PendingChangeView pending(PendingChange change) {
    return new PendingChangeView(change.mode().name(), change.effectiveAt());
  }

  private static ActivationView activation(Entry entry, CourseAiFunctionsReadPort.Terms terms) {
    if (entry == null) {
      return null;
    }
    var suspension = entry.suspension();
    return new ActivationView(true, entry.status(), suspension == null ? null : suspension.reason(),
        terms == null ? null : terms.studentCapUsd(), terms == null ? null : terms.studentCapPeriod(),
        terms == null ? null : terms.termsVersion(), terms == null ? null : terms.acceptedAt());
  }

  // Una función: estado efectivo (AVAILABLE, DEGRADED o UNAVAILABLE), modo
  // de hoy, cambio programado, respaldo, activación de quien mira (o null) y
  // el modelo del índice RAG (EMBEDDING) o el calibrado (EVALUATOR).
  public record FunctionState(ModelFunction function, String effectiveStatus, String unavailableReason, String effectiveMode,
      PendingChangeView pendingChange, Fallback fallback, ActivationView activation, String ragIndexModel,
      String calibratedModel) { }

  /** @param mode modo al que pasa
   * @param effectiveAt desde cuándo */
  public record PendingChangeView(String mode, Instant effectiveAt) { }

  /** @param enabled si hay respaldo a la organización
   * @param capUsd tope, o {@code null}
   * @param capPeriod período del tope, o {@code null}
   * @param remainingUsd saldo del período, o {@code null} sin tope */
  public record Fallback(boolean enabled, BigDecimal capUsd, String capPeriod, BigDecimal remainingUsd) { }

  // La activación de quien mira: estado (ACTIVE, SUSPENDED o UNAVAILABLE),
  // motivo de la suspensión, tope por alumno y términos aceptados.
  public record ActivationView(boolean enabled, String status, String suspendedReason, BigDecimal studentCapUsd,
      String studentCapPeriod, String termsVersion, Instant acceptedAt) { }
}
