package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort.AvailableModel;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort.FunctionModel;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort.FunctionPin;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort.PinnedModel;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort.Policy;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort.KeyStatus;
import ar.edu.utn.frc.tup.piv.llm.application.functiongate.FunctionGate;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseRosterPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort.ProviderImpact;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.Assistance;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Política del curso para la key del alumno: cuándo el asistente la usa, qué
 * modelos del sistema se fijan por proveedor y cuántos alumnos ya la cargaron.
 * Sin política el curso se comporta como siempre: solo la key del sistema. */
@Service
public class CourseStudentKeyPolicyService {
  /** Modo sin key del alumno; es el que rige sin política. */
  public static final String SYSTEM_ONLY = "SYSTEM_ONLY";
  /** Modos de práctica admitidos. */
  private static final Set<String> PRACTICE_MODES = Set.of(SYSTEM_ONLY, "STUDENT_THEN_SYSTEM", "STUDENT_ONLY");
  /** Tope de alumnos por consulta de estado. */
  public static final int MAX_STUDENTS = 500;
  /** Estado de un alumno con una key que sirve. */
  public static final String CONFIGURED = "CONFIGURED";
  /** Estado de un alumno con keys, todas fallidas. */
  public static final String FAILING = "FAILING";
  /** Estado de un alumno sin key. */
  public static final String MISSING = "MISSING";
  /** Código del error de un modelo que el ADMIN no habilitó para la función. */
  public static final String BYOK_MODEL_NOT_ENABLED = "BYOK_MODEL_NOT_ENABLED";
  /** Campo de los modelos en los errores de validación. */
  private static final String MODELS_FIELD = "models";

  /** Política y modelos por curso. */
  private final CourseStudentKeyPolicyPort policies;
  /** Keys de los alumnos. */
  private final StudentAssistantKeyPort keys;
  /** Proveedores admitidos. */
  private final StudentKeyCatalog catalog;
  /** Validación de los modelos pedidos. */
  private final PolicyChoiceValidator choices;
  /** Organización del pedido. */
  private final OrganizationScopeContext organizations;
  /** Reloj del servicio. */
  private final Clock clock;
  /** Padrón del curso, de Courses. */
  private final CourseRosterPort roster;
  /** Estado efectivo de cada función. */
  private final FunctionGate gate;
  /** Interruptor de las keys de alumnos de la organización. */
  private final StudentKeySettingsService settings;

  // Dependencies injected by Spring; package-private because only the
  // container builds it.
  CourseStudentKeyPolicyService(CourseStudentKeyPolicyPort policiesParam, StudentAssistantKeyPort keysParam,
      StudentKeyCatalog catalogParam, OrganizationScopeContext organizationsParam, Clock clockParam,
      CourseRosterPort rosterParam, StudentKeyAvailability availabilityParam) {
    this.roster = rosterParam;
    this.gate = availabilityParam.gate();
    this.policies = policiesParam;
    this.keys = keysParam;
    this.catalog = catalogParam;
    this.choices = new PolicyChoiceValidator(catalogParam);
    this.organizations = organizationsParam;
    this.clock = clockParam;
    this.settings = availabilityParam.settings();
  }

  /** @param course curso (cohorte)
   * @return la política del curso y los modelos que puede fijar */
  public PolicyView view(UUID course) {
    UUID organization = organizations.requireOrganizationId();
    return viewOf(organization, course);
  }

  /** @param course curso (cohorte)
   * @return el modo de práctica; {@code SYSTEM_ONLY} si no hay política */
  public String practiceMode(UUID course) {
    UUID organization = organizations.requireOrganizationId();
    return policies.find(organization, course).map(Policy::practiceMode).orElse(SYSTEM_ONLY);
  }

  /** El modo que rige hoy: el configurado, salvo que ningún nivel admita la
   * key del alumno (función apagada o en TEACHER_KEY_ONLY), en cuyo caso es
   * SYSTEM_ONLY. Practical congela este valor al abrir el intento.
   * @param course curso (cohorte)
   * @return el modo de práctica que rige */
  public String effectivePracticeMode(UUID course) {
    UUID organization = organizations.requireOrganizationId();
    if (!settings.studentKeysOn(organization)) {
      return SYSTEM_ONLY;
    }
    String configured = policies.find(organization, course).map(Policy::practiceMode).orElse(SYSTEM_ONLY);
    boolean useful = !SYSTEM_ONLY.equals(configured)
        && effective(organization, course).stream().anyMatch(LevelState::byokApplicable);
    return useful ? configured : SYSTEM_ONLY;
  }

  /** @param course curso (cohorte)
   * @return el estado de los tres niveles, con si admiten la key del alumno */
  public List<LevelState> levels(UUID course) {
    return effective(organizations.requireOrganizationId(), course);
  }

  /** Reemplaza la política; valida y guarda con el lock del catálogo tomado.
   * @param course curso (cohorte)
   * @param change modo, evaluación pedida y modelos a fijar
   * @param actor docente o administrador que la cambia
   * @return la política guardada */
  @Transactional
  public PolicyView replace(UUID course, Change change, UUID actor) {
    UUID organization = organizations.requireOrganizationId();
    policies.lockCatalog(organization);
    List<String> admittedIds = catalog.admittedIds(organization, List.of(course));
    List<AvailableModel> available = policies.availableModels(organization, course, admittedIds);
    List<FunctionModel> enabled = policies.availableByFunction(organization, course, admittedIds);
    List<FunctionPin> saved = policies.find(organization, course).map(Policy::pins).orElse(List.of());
    KeptPins kept = new KeptPins(available, enabled, saved);
    validate(course, change, available, kept);
    List<FunctionPin> pins = change.models().stream()
        .map(choice -> kept.preserved(choice).orElseGet(() -> pin(choice, available))).toList();
    List<PinnedModel> codeAgent = pins.stream()
        .filter(pin -> CourseStudentKeyPolicyPort.CODE_AGENT.equals(pin.function()))
        .map(pin -> new PinnedModel(pin.provider(), pin.deploymentId(), pin.modelId())).toList();
    policies.save(new Policy(organization, course, change.practiceMode(), SYSTEM_ONLY, codeAgent, actor,
        clock.instant(), pins));
    return viewOf(organization, course);
  }

  /** Quita la política: el curso vuelve a usar solo la key del sistema.
   * @param course curso (cohorte) */
  public void remove(UUID course) {
    policies.delete(organizations.requireOrganizationId(), course);
  }

  /** Estado de las keys de los alumnos del padrón del curso.
   * @param course curso (cohorte)
   * @param studentIds filtro opcional, hasta {@link #MAX_STUDENTS}; vacío = todo
   * @param caller quien consulta, para la trazabilidad hacia Courses
   * @return estado de cada alumno y los totales */
  public KeyReport report(UUID course, List<UUID> studentIds, CallerIdentity caller) {
    if (studentIds.size() > MAX_STUDENTS) {
      throw CatalogCodes.unprocessable("Se pueden consultar hasta " + MAX_STUDENTS + " alumnos por pedido.",
          "student_ids", CatalogCodes.VALIDATION_OUT_OF_RANGE, Map.of("max", MAX_STUDENTS));
    }
    UUID organization = organizations.requireOrganizationId();
    List<UUID> rostered = rosterStudents(course, caller);
    Set<UUID> inRoster = new HashSet<>(rostered);
    List<UUID> scope = studentIds.isEmpty() ? rostered : studentIds.stream().filter(inRoster::contains).toList();
    Optional<Policy> policy = policies.find(organization, course);
    Set<String> relevant = relevantProviders(organization, course, policy);
    Map<UUID, List<KeyStatus>> byStudent = new LinkedHashMap<>();
    scope.forEach(id -> byStudent.put(id, new ArrayList<>()));
    keys.statusesOf(organization, scope).stream().filter(status -> relevant.contains(status.provider()))
        .forEach(status -> byStudent.get(status.studentId()).add(status));
    List<StudentKeyStatus> students = byStudent.entrySet().stream()
        .map(entry -> statusOf(entry.getKey(), entry.getValue())).toList();
    return new KeyReport(policy.map(Policy::practiceMode).orElse(SYSTEM_ONLY), students,
        count(students, MISSING), count(students, FAILING));
  }

  /** Cuántos alumnos del padrón usan un proveedor, para avisar antes de
   * quitarlo de la política.
   * @param course curso (cohorte)
   * @param provider nombre público del proveedor
   * @param caller quien consulta
   * @return conteo de principales y respaldos, sin identificar alumnos */
  public ProviderImpact providerImpact(UUID course, String provider, CallerIdentity caller) {
    if (provider == null || catalog.find(organizations.requireOrganizationId(), provider, List.of(course)).isEmpty()) {
      throw invalid("El proveedor no está admitido.", "provider");
    }
    UUID organization = organizations.requireOrganizationId();
    return keys.providerImpact(organization, rosterStudents(course, caller), provider);
  }

  private List<UUID> rosterStudents(UUID course, CallerIdentity caller) {
    return roster.rolesOf(course, caller).entrySet().stream()
        .filter(entry -> "STUDENT".equalsIgnoreCase(entry.getValue()) || "ALUMNO".equalsIgnoreCase(entry.getValue()))
        .map(Map.Entry::getKey).sorted().toList();
  }

  private List<LevelState> effective(UUID organization, UUID course) {
    List<LevelState> levels = new ArrayList<>();
    for (Assistance level : Assistance.values()) {
      levels.add(levelState(level, organization, course));
    }
    return levels;
  }

  private LevelState levelState(Assistance level, UUID organization, UUID course) {
    var function = level.modelFunction();
    var domain = level == Assistance.SOCRATIC_TUTOR ? AiCallDomain.TUTOR : AiCallDomain.ASSISTANT;
    FunctionGate.Reason student = gate.inspect(new FunctionGate.Request(function, organization, course, domain,
        FunctionGate.Source.STUDENT)).reason();
    // En TEACHER_KEY_ONLY el Agente de código responde con la key del alumno
    // o la del docente: el nivel está disponible si el docente puede servirlo.
    FunctionGate.Reason reason = student == FunctionGate.Reason.ALLOWED
        ? FunctionGate.reasonForLevel(gate, new FunctionGate.Request(function, organization, course, domain,
            FunctionGate.Source.SYSTEM))
        : student;
    boolean available = reason == FunctionGate.Reason.ALLOWED;
    boolean byok = level != Assistance.SOCRATIC_TUTOR && settings.studentKeysOn(organization)
        && student == FunctionGate.Reason.ALLOWED;
    return new LevelState(level.name(), function.name().toLowerCase(java.util.Locale.ROOT), available,
        available ? null : reason.name(), byok);
  }

  private PolicyView viewOf(UUID organization, UUID course) {
    List<String> admittedIds = catalog.admittedIds(organization, List.of(course));
    List<AvailableModel> available = policies.availableModels(organization, course, admittedIds);
    List<FunctionModel> enabled = policies.availableByFunction(organization, course, admittedIds).stream()
        .filter(model -> CourseStudentKeyPolicyPort.CODE_AGENT.equals(model.function())).toList();
    List<LevelState> levels = effective(organization, course);
    StudentKeySettingsService.State state = settings.current(organization);
    return policies.find(organization, course)
        .map(policy -> new PolicyView(course, true, policy, available, admittedIds, enabled, levels,
            state.enabled(), state.lockedReason()))
        .orElseGet(() -> new PolicyView(course, false, null, available, admittedIds, enabled, levels,
            state.enabled(), state.lockedReason()));
  }

  private Set<String> relevantProviders(UUID organization, UUID course, Optional<Policy> policy) {
    Set<String> pinned = new HashSet<>();
    policy.ifPresent(found -> found.models().forEach(model -> pinned.add(model.provider())));
    return pinned.isEmpty() ? new HashSet<>(catalog.admittedIds(organization, List.of(course))) : pinned;
  }

  private static StudentKeyStatus statusOf(UUID student, Collection<KeyStatus> own) {
    boolean active = own.stream().anyMatch(key -> StudentAssistantKeyPort.ACTIVE.equals(key.status()));
    String status = active ? CONFIGURED : own.isEmpty() ? MISSING : FAILING;
    Set<String> providers = new TreeSet<>();
    own.stream().filter(key -> active == StudentAssistantKeyPort.ACTIVE.equals(key.status()))
        .forEach(key -> providers.add(key.provider()));
    return new StudentKeyStatus(student, status, List.copyOf(providers));
  }

  private static int count(List<StudentKeyStatus> students, String status) {
    return (int) students.stream().filter(student -> status.equals(student.status())).count();
  }

  private FunctionPin pin(ModelChoice choice, List<AvailableModel> available) {
    AvailableModel found = available.stream()
        .filter(model -> model.deploymentId().equals(choice.deploymentId()) && model.provider().equals(choice.provider()))
        .findFirst().orElseThrow(() -> invalid("El modelo no está disponible para este curso.", MODELS_FIELD));
    return new FunctionPin(found.provider(), choice.functionOrDefault(), found.deploymentId(), found.modelId());
  }

  private void validate(UUID course, Change change, List<AvailableModel> available, KeptPins kept) {
    if (!PRACTICE_MODES.contains(change.practiceMode())) {
      throw invalid("El modo de práctica no es válido.", "practice_mode");
    }
    if (change.assessmentMode() != null && !SYSTEM_ONLY.equals(change.assessmentMode())) {
      throw invalid("En evaluación siempre rige la key del sistema.", "assessment_mode");
    }
    if (!SYSTEM_ONLY.equals(change.practiceMode()) && change.models().isEmpty()) {
      throw invalid("Hay que fijar al menos un modelo del sistema.", MODELS_FIELD);
    }
    List<ModelChoice> fresh = kept.fresh(change.models());
    choices.require(organizations.requireOrganizationId(), course, fresh);
    PolicyChoiceValidator.requireUnique(change.models());
    for (ModelChoice choice : fresh) {
      FunctionPin pinned = pin(choice, available);
      if (!kept.marked(pinned.deploymentId(), pinned.function())) {
        throw CatalogCodes.unprocessable("El modelo no está habilitado para esta función.", MODELS_FIELD,
            BYOK_MODEL_NOT_ENABLED, Map.of("function", pinned.function()));
      }
    }
  }

  private static RuntimeException invalid(String detail, String field) {
    return CatalogCodes.unprocessable(detail, field, CatalogCodes.VALIDATION_INVALID_VALUE, Map.of());
  }

  // - provider: nombre público del proveedor
  // - function: {@code tutor} o {@code code_agent}; {@code null} equivale a
  //   {@code code_agent}
  // - deploymentId: despliegue del sistema que se fija
  public record ModelChoice(String provider, String function, UUID deploymentId) {
    /** @return la función pedida, o {@code code_agent} si no vino */
    String functionOrDefault() {
      return function == null ? CourseStudentKeyPolicyPort.CODE_AGENT : function;
    }
  }

  /** @param practiceMode modo de práctica pedido
   * @param assessmentMode modo de evaluación si el cliente lo envió, o {@code null}
   * @param models modelos a fijar, en orden */
  public record Change(String practiceMode, String assessmentMode, List<ModelChoice> models) { }

  // - courseId: curso
  // - configured: si el curso tiene política propia
  // - policy: la política, o {@code null} si no está configurada
  // - available: modelos que el curso puede fijar
  // - admittedProviders: proveedores admitidos
  // - enabled: modelos habilitados por el ADMIN, una entrada por (modelo,
  //   función)
  // - effective: estado efectivo de los tres niveles
  // - organizationEnabled: si la organización prendió las keys de alumnos
  // - organizationLockedReason: CODE_AGENT_OFF si el Agente de código la bloquea
  public record PolicyView(UUID courseId, boolean configured, Policy policy, List<AvailableModel> available,
      List<String> admittedProviders, List<FunctionModel> enabled, List<LevelState> effective,
      boolean organizationEnabled, String organizationLockedReason) {
    /** @return modelos fijados de todas las funciones, con si siguen habilitados */
    public List<PinnedView> pinned() {
      if (policy == null) {
        return List.of();
      }
      return policy.pins().stream().map(pin -> new PinnedView(pin, enabled.stream().anyMatch(
          model -> model.deploymentId().equals(pin.deploymentId()) && model.function().equals(pin.function()))))
          .toList();
    }

    /** @return modo de práctica vigente */
    public String practiceMode() {
      return policy == null ? SYSTEM_ONLY : policy.practiceMode();
    }

    /** @return modelos fijados */
    public List<PinnedModel> models() {
      return policy == null ? List.of() : policy.models();
    }
  }

  /** @param assistance nivel de asistencia
   * @param function función que lo sirve ({@code tutor} o {@code code_agent})
   * @param available si la función responde
   * @param reason por qué no responde, o {@code null}
   * @param byokApplicable si la función admite la key del alumno (falso
   *     con la función apagada, sin moderador o en TEACHER_KEY_ONLY) */
  public record LevelState(String assistance, String function, boolean available, String reason,
      boolean byokApplicable) {
    /** Estado sin dato de la key del alumno: se aplica si la función responde.
     * @param assistanceParam nivel de asistencia
     * @param functionParam función que lo sirve
     * @param availableParam si la función responde
     * @param reasonParam por qué no responde, o {@code null} */
    public LevelState(String assistanceParam, String functionParam, boolean availableParam, String reasonParam) {
      this(assistanceParam, functionParam, availableParam, reasonParam, availableParam);
    }
  }

  // - pin: modelo fijado
  // - valid: si sigue habilitado por el ADMIN para esa función y disponible
  //   para el curso
  public record PinnedView(FunctionPin pin, boolean valid) { }

  /** @param studentId alumno
   * @param status {@code CONFIGURED}, {@code FAILING} o {@code MISSING}
   * @param providers proveedores de sus keys */
  public record StudentKeyStatus(UUID studentId, String status, List<String> providers) { }

  /** @param practiceMode modo de práctica vigente
   * @param students estado de cada alumno consultado
   * @param withoutKey alumnos sin key
   * @param failing alumnos con keys todas fallidas */
  public record KeyReport(String practiceMode, List<StudentKeyStatus> students, int withoutKey, int failing) { }
}
