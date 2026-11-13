package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.functiongate.FunctionGate;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AssistantTurnCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AssistantTurnCredentialPort.TurnCredential;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort.FunctionPin;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort.Policy;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort.StoredKey;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.NextTurnSource;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.SkippedKey;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentKeyException;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentKeyFailure;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.Assistance;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Qué credencial usa cada turno del asistente: una key del alumno (principal o respaldo) o la del
 * sistema. La cadena se evalúa una sola vez, al empezar el turno, y la elección vale para todos
 * sus pasos. La key del alumno solo entra en práctica, con el modo que la práctica congeló y
 * mientras el curso la admita; una key cuyo proveedor el curso no admite, o sin un modelo fijado
 * y habilitado para la función del nivel, se saltea. Lo que una falla deja para el turno
 * siguiente se calcula con la misma regla que ese turno va a usar y se guarda con la falla. */
@Component
public class StudentKeyRouting {
  /** Único modo de intento que admite la key del alumno. */
  public static final String PRACTICE = "PRACTICE";
  /** Modo que cae a la key del sistema si la del alumno no sirve. */
  public static final String STUDENT_THEN_SYSTEM = "STUDENT_THEN_SYSTEM";
  /** Modo que exige la key del alumno. */
  public static final String STUDENT_ONLY = "STUDENT_ONLY";
  /** Rol de la key que el alumno puso primera. */
  public static final String ROLE_PRIMARY = "PRIMARY";
  /** Rol de la key de respaldo. */
  public static final String ROLE_BACKUP = "BACKUP";
  /** Motivo de salto: el curso no tiene ninguna fila de ese proveedor. */
  public static final String PROVIDER_NOT_ADMITTED = "provider_not_admitted";
  /** Motivo de salto: sin modelo fijado y habilitado para la función del nivel. */
  public static final String NO_MODEL_FOR_FUNCTION = "no_model_for_function";
  /** Motivo de salto: la key está suspendida. */
  public static final String SUSPENDED = "suspended";
  /** Motivo de salto: la key falló y no se vuelve a probar sola. */
  public static final String FAILING = "failing";
  /** Motivo de salto: la key no tiene cuota y la espera no venció. */
  public static final String QUOTA_COOLDOWN = "quota_cooldown";
  /** Modo sin key del alumno. */
  private static final String SYSTEM_ONLY = "SYSTEM_ONLY";
  /** Razón con la que una key sin cuota queda en espera. */
  private static final String QUOTA_REASON = StudentKeyFailure.STUDENT_KEY_QUOTA.name();
  /** Profundidad máxima de la cadena de causas que se recorre. */
  private static final int MAX_CAUSES = 16;
  /** Espera que rige si la configuración no trae otra. */
  private static final Duration DEFAULT_COOLDOWN = Duration.ofHours(1);
  /** Log. */
  private static final Logger LOG = LoggerFactory.getLogger(StudentKeyRouting.class);
  /** Serializa las keys salteadas de la fila del turno. */
  private static final ObjectMapper JSON = new ObjectMapper();
  /** Forma de las keys salteadas guardadas. */
  private static final TypeReference<List<SkippedKey>> SKIPPED_TYPE = new TypeReference<>() { };

  /** Keys de los alumnos. */
  private final StudentAssistantKeyPort keys;
  /** Política de los cursos. */
  private final CourseStudentKeyPolicyPort policies;
  /** Credencial fijada por turno. */
  private final AssistantTurnCredentialPort turns;
  /** Modelos: elige el candidato real del sistema cuando el turno sale por él. */
  private final ModelInvocationService models;
  /** Compuerta de función: si rechaza, ninguna key se toca. */
  private final FunctionGate gate;
  /** Reloj. */
  private final Clock clock;
  /** Espera antes de reintentar una key que falló por cuota. */
  private final Duration quotaCooldown;

  /** @param keysParam keys de los alumnos
   * @param policiesParam política de los cursos
   * @param turnsParam credencial fijada por turno
   * @param modelsParam modelos, para fijar el candidato real del sistema
   * @param gateParam compuerta de función
   * @param clockParam reloj
   * @param cooldownParam espera de una key sin cuota */
  public StudentKeyRouting(StudentAssistantKeyPort keysParam, CourseStudentKeyPolicyPort policiesParam,
      AssistantTurnCredentialPort turnsParam, ModelInvocationService modelsParam, FunctionGate gateParam,
      Clock clockParam, @Value("${llm.student-keys.quota-cooldown:PT1H}") Duration cooldownParam) {
    this.keys = keysParam;
    this.policies = policiesParam;
    this.turns = turnsParam;
    this.models = modelsParam;
    this.gate = gateParam;
    this.clock = clockParam;
    this.quotaCooldown = cooldownParam == null ? DEFAULT_COOLDOWN : cooldownParam;
  }

  /** Dueño de la credencial de una llamada. */
  public enum Scope {
    /** Key del sistema (global o del curso). */
    SYSTEM,
    /** Key del alumno. */
    STUDENT
  }

  /** @param organizationId organización de la llamada
   * @param domain dominio de la llamada
   * @param assistance nivel del asistente
   * @param function función del modelo
   * @param studentId alumno
   * @param attemptId intento del turno
   * @param courseCohortId curso
   * @param attemptMode modo del intento tal como llegó
   * @param studentKeyMode modo que la práctica congeló
   * @param turnId turno del asistente */
  public record ChoiceRequest(UUID organizationId, AiCallDomain domain, Assistance assistance,
      ModelFunction function, UUID studentId, UUID attemptId, UUID courseCohortId, String attemptMode, String studentKeyMode,
      String turnId) { }

  /** @param scope dueño de la credencial
   * @param credentialId key del alumno, o la credencial real del sistema que fijó el turno
   * @param provider proveedor de la key del alumno o del candidato del sistema
   * @param modelId modelo fijado por el curso para la función, o el del turno si sale el sistema
   * @param deploymentId despliegue que fija el modelo; con el sistema, el que fijó el turno
   * @param role {@code PRIMARY} o {@code BACKUP} con la key del alumno; {@code null} con el sistema
   * @param skipped keys que se saltearon al decidir el turno
   * @param chainEvaluated si el curso ofrecía la key del alumno y la cadena se evaluó para este turno
   * @param origin pedido que originó el turno, {@code null} fuera de la cadena */
  public record CredentialChoice(Scope scope, UUID credentialId, String provider, String modelId,
      UUID deploymentId, String role, List<SkippedKey> skipped, boolean chainEvaluated, ChoiceRequest origin) {
    /** Copia defensiva de las keys salteadas. */
    public CredentialChoice {
      skipped = skipped == null ? List.of() : List.copyOf(skipped);
    }

    /** @return la elección de siempre: key del sistema sin fijar nada */
    public static CredentialChoice system() {
      return new CredentialChoice(Scope.SYSTEM, null, null, null, null, null, List.of(), false, null);
    }

    /** @return si la llamada sale con la key del alumno */
    public boolean student() {
      return scope == Scope.STUDENT;
    }

    /** @return si el sistema fijó para el turno su credencial y despliegue reales */
    public boolean pinnedSystem() {
      return scope == Scope.SYSTEM && deploymentId != null;
    }

    /** @return {@code STUDENT}, {@code STUDENT_BACKUP}, {@code STUDENT_FALLBACK} u {@code ORG} */
    public String routingReason() {
      if (student()) {
        return ROLE_BACKUP.equals(role) ? "STUDENT_BACKUP" : "STUDENT";
      }
      return chainEvaluated ? "STUDENT_FALLBACK" : "ORG";
    }
  }

  /** @param source fuente del turno
   * @param provider proveedor de la key que se usaría, {@code null} con el sistema o sin fuente
   * @param skipped keys salteadas
   * @param unavailableReason por qué no hay fuente cuando {@code source} es {@code NONE} */
  public record Resolution(NextTurnSource source, String provider, List<SkippedKey> skipped,
      StudentKeyFailure unavailableReason) { }

  /** @param request datos del paso
   * @return la credencial del turno
   * @throws StudentKeyException 424 si el modo exige la key del alumno y ninguna sirve, o si la key
   *     cambió desde que empezó el turno */
  @Transactional
  public CredentialChoice choose(ChoiceRequest request) {
    if (!eligible(request)) {
      return CredentialChoice.system();
    }
    if (request.function() != null) {
      gate.require(new FunctionGate.Request(request.function(), request.organizationId(),
          request.courseCohortId(), request.domain(), FunctionGate.Source.STUDENT));
    }
    // La decisión se serializa por turno: dos pasos concurrentes terminan con la misma elección.
    turns.lockTurn(request.organizationId(), request.studentId(), request.attemptId(), request.turnId());
    var fixed = find(request);
    if (fixed.isEmpty()) {
      turns.insertIfAbsent(row(request, decide(request)));
      fixed = find(request);
    }
    return fixed.map(row -> fromRow(request, row)).orElse(CredentialChoice.system());
  }

  /** Qué usaría hoy un turno nuevo de este alumno, sin escribir nada ni tocar el estado de ninguna
   * key. Lo usan las vistas por curso.
   * @param request datos del turno hipotético
   * @return la fuente del turno, las keys que se saltearían y el proveedor de la key elegida */
  @Transactional(readOnly = true)
  public Resolution resolve(ChoiceRequest request) {
    Optional<Policy> policy = policyOf(request);
    if (policy.isEmpty() || SYSTEM_ONLY.equals(policy.get().practiceMode())) {
      return new Resolution(NextTurnSource.SYSTEM, null, List.of(), null);
    }
    boolean fallback = STUDENT_THEN_SYSTEM.equals(request.studentKeyMode());
    Evaluation evaluation = evaluate(request, policy.get(), fallback, previousAvoid(request));
    if (evaluation.picked()) {
      return new Resolution(sourceOf(evaluation.key()), evaluation.pin().provider(), evaluation.skipped(), null);
    }
    return new Resolution(fallback ? NextTurnSource.SYSTEM : NextTurnSource.NONE, null, evaluation.skipped(),
        fallback ? null : missingReason(evaluation));
  }

  /** La key sirvió: queda activa y con su último uso, salvo que otro paso del mismo turno ya la
   * haya dado por fallida: esa falla manda y es la que el turno siguiente respeta.
   * @param choice credencial usada */
  @Transactional
  public void succeeded(CredentialChoice choice) {
    ChoiceRequest origin = choice.origin();
    if (origin != null) {
      turns.lockTurn(origin.organizationId(), origin.studentId(), origin.attemptId(), origin.turnId());
      if (failureOf(origin).isPresent()) {
        return;
      }
    }
    keys.markActive(choice.credentialId());
    keys.touchLastUsed(choice.credentialId(), clock.instant());
  }

  /** La key falló en el turno: se anota, se calcula y se guarda qué usará el turno siguiente, y el
   * paso responde con la razón. Todo en la misma transacción y bajo el lock del turno.
   * @param choice credencial usada
   * @param failure lo que falló
   * @return el error 424 del paso */
  @Transactional
  public StudentKeyException failed(CredentialChoice choice, RuntimeException failure) {
    StudentKeyFailure reason = reasonOf(failure);
    ChoiceRequest origin = choice.origin();
    turns.lockTurn(origin.organizationId(), origin.studentId(), origin.attemptId(), origin.turnId());
    Optional<TurnCredential> recorded = failureOf(origin);
    if (recorded.isPresent()) {
      // Otro paso del mismo turno ya falló: la key no se vuelve a contar y la fuente es la misma.
      return StudentKeyException.inTurn(reason, NextTurnSource.valueOf(recorded.get().nextTurnSource()),
          choice.skipped());
    }
    Instant now = clock.instant();
    if (reason == StudentKeyFailure.STUDENT_KEY_FAILED) {
      keys.recordFailure(choice.credentialId(), reason.name(), now);
    } else {
      keys.markFailing(choice.credentialId(), reason.name(), now);
    }
    Integer version = find(origin).map(TurnCredential::secretVersion).orElse(null);
    NextTurnSource next = nextSource(origin, new Avoid(choice.credentialId(), version));
    turns.recordNextTurnSource(origin.organizationId(), origin.studentId(), origin.attemptId(), origin.turnId(),
        next.name());
    return StudentKeyException.inTurn(reason, next, choice.skipped());
  }

  private Optional<TurnCredential> find(ChoiceRequest request) {
    return turns.find(request.organizationId(), request.studentId(), request.attemptId(), request.turnId());
  }

  private Optional<TurnCredential> failureOf(ChoiceRequest origin) {
    return find(origin).filter(row -> row.nextTurnSource() != null);
  }

  private static StudentKeyFailure reasonOf(Throwable failure) {
    Throwable cause = failure;
    for (int depth = 0; cause != null && depth < MAX_CAUSES; depth++) {
      if (cause instanceof ProviderException provider) {
        return StudentKeyFailure.of(provider);
      }
      cause = cause.getCause();
    }
    return StudentKeyFailure.STUDENT_KEY_FAILED;
  }

  // Las condiciones 1 a 5: sin ellas no se lee ni se escribe nada.
  private static boolean eligible(ChoiceRequest request) {
    boolean mode = STUDENT_THEN_SYSTEM.equals(request.studentKeyMode())
        || STUDENT_ONLY.equals(request.studentKeyMode());
    return request.domain() == AiCallDomain.ASSISTANT && request.assistance() != null
        && PRACTICE.equals(request.attemptMode()) && request.attemptId() != null
        && request.turnId() != null && !request.turnId().isBlank() && mode
        && request.organizationId() != null && request.studentId() != null;
  }

  // Lo decidido en el primer paso del turno y la versión del secreto de la key con la que empezó.
  private record Decision(CredentialChoice choice, Integer secretVersion) { }

  // Key que el turno anterior dio por fallida y que el siguiente evita mientras no se haya recuperado.
  private record Avoid(UUID credentialId, Integer secretVersion) { }

  // Una key que no entró en la cadena y por qué.
  private record Skip(StoredKey key, String reason) {
    SkippedKey publicForm() {
      return new SkippedKey(key.provider(), reason);
    }
  }

  // Resultado de recorrer la cadena: la key elegida con su modelo, o ninguna, y lo que se salteó.
  private record Evaluation(StoredKey key, FunctionPin pin, List<Skip> skips) {
    boolean picked() {
      return key != null;
    }

    List<SkippedKey> skipped() {
      return skips.stream().map(Skip::publicForm).toList();
    }
  }

  // Primer paso del turno: la política vigente, el estado de las keys y el turno anterior deciden.
  private Decision decide(ChoiceRequest request) {
    Optional<Policy> policy = policyOf(request);
    if (policy.isEmpty() || SYSTEM_ONLY.equals(policy.get().practiceMode())) {
      return system(request, null);
    }
    boolean fallback = STUDENT_THEN_SYSTEM.equals(request.studentKeyMode());
    Evaluation evaluation = evaluate(request, policy.get(), fallback, previousAvoid(request));
    if (evaluation.picked()) {
      StoredKey key = evaluation.key();
      annotateChange(request, sourceOf(key));
      return new Decision(new CredentialChoice(Scope.STUDENT, key.credentialId(), evaluation.pin().provider(),
          evaluation.pin().modelId(), evaluation.pin().deploymentId(), roleOf(key), evaluation.skipped(), true,
          request), key.secretVersion());
    }
    annotateChange(request, fallback ? NextTurnSource.SYSTEM : NextTurnSource.NONE);
    if (fallback) {
      return system(request, evaluation.skipped());
    }
    throw StudentKeyException.inTurn(missingReason(evaluation), NextTurnSource.NONE, evaluation.skipped());
  }

  private Optional<Policy> policyOf(ChoiceRequest request) {
    return request.courseCohortId() == null ? Optional.empty()
        : policies.find(request.organizationId(), request.courseCohortId());
  }

  // La función cuyo modelo fija el docente: el tutor socrático usa tutor; Ask y Agent, code_agent.
  private static String functionOf(ChoiceRequest request) {
    return request.assistance() == Assistance.SOCRATIC_TUTOR
        ? CourseStudentKeyPolicyPort.TUTOR : CourseStudentKeyPolicyPort.CODE_AGENT;
  }

  private static String roleOf(StoredKey key) {
    return key.priority() <= 1 ? ROLE_PRIMARY : ROLE_BACKUP;
  }

  private static NextTurnSource sourceOf(StoredKey key) {
    return ROLE_PRIMARY.equals(roleOf(key)) ? NextTurnSource.STUDENT_PRIMARY : NextTurnSource.STUDENT_BACKUP;
  }

  // Recorre las keys en el orden del alumno y devuelve la primera que entra. La key que el turno
  // anterior dio por fallida se deja para el final: solo se reintenta si el modo exige la key del
  // alumno y no hay otra, porque cortar el asistente por una falla pasajera no tiene salida.
  private Evaluation evaluate(ChoiceRequest request, Policy policy, boolean fallback, Avoid avoid) {
    List<StoredKey> stored = keys.list(request.organizationId(), request.studentId());
    String function = functionOf(request);
    Set<String> admitted = policy.pins().stream().map(FunctionPin::provider).collect(Collectors.toSet());
    Set<UUID> enabled = stored.isEmpty() ? Set.of() : keys.enabledDeployments(request.organizationId(), function,
        policy.pins().stream().filter(candidate -> candidate.function().equals(function))
            .map(FunctionPin::deploymentId).toList());
    Instant retryBefore = clock.instant().minus(quotaCooldown);
    List<Skip> skips = new ArrayList<>();
    Evaluation avoided = null;
    for (StoredKey key : stored) {
      Optional<FunctionPin> pin = policy.pins().stream()
          .filter(candidate -> candidate.provider().equals(key.provider()) && candidate.function().equals(function))
          .findFirst();
      String reason = skipReason(key, admitted, pin, enabled, retryBefore);
      if (reason != null) {
        skips.add(new Skip(key, reason));
      } else if (isAvoided(key, avoid)) {
        avoided = avoided == null ? new Evaluation(key, pin.get(), List.of()) : avoided;
      } else {
        return new Evaluation(key, pin.get(), skips);
      }
    }
    if (avoided != null && !fallback) {
      return new Evaluation(avoided.key(), avoided.pin(), skips);
    }
    return new Evaluation(null, null, skips);
  }

  private static boolean isAvoided(StoredKey key, Avoid avoid) {
    return avoid != null && key.credentialId().equals(avoid.credentialId()) && key.consecutiveFailures() > 0
        && (avoid.secretVersion() == null || avoid.secretVersion() == key.secretVersion());
  }

  // Los tres filtros del curso (proveedor admitido, modelo fijado, modelo habilitado) y después el
  // estado de la key. Devuelve null si la key entra.
  private static String skipReason(StoredKey key, Set<String> admitted, Optional<FunctionPin> pin,
      Set<UUID> enabled, Instant retryBefore) {
    if (!admitted.contains(key.provider())) {
      return PROVIDER_NOT_ADMITTED;
    }
    if (pin.isEmpty() || !enabled.contains(pin.get().deploymentId())) {
      return NO_MODEL_FOR_FUNCTION;
    }
    if (StudentAssistantKeyPort.SUSPENDED.equals(key.status())) {
      return SUSPENDED;
    }
    if (StudentAssistantKeyPort.ACTIVE.equals(key.status())) {
      return null;
    }
    if (!QUOTA_REASON.equals(key.lastFailureReason())) {
      return FAILING;
    }
    boolean waited = key.lastFailureAt() != null && !key.lastFailureAt().isAfter(retryBefore);
    return waited ? null : QUOTA_COOLDOWN;
  }

  // El turno anterior del intento, si terminó en falla de su key.
  private Avoid previousAvoid(ChoiceRequest request) {
    if (request.attemptId() == null || request.turnId() == null) {
      return null;
    }
    return turns.findPrevious(request.organizationId(), request.studentId(), request.attemptId(), request.turnId())
        .filter(row -> row.nextTurnSource() != null && Scope.STUDENT.name().equals(row.credentialScope())
            && row.credentialId() != null)
        .map(row -> new Avoid(row.credentialId(), row.secretVersion())).orElse(null);
  }

  // Lo que el turno siguiente usaría, con la misma regla con la que ese turno va a elegir.
  private NextTurnSource nextSource(ChoiceRequest origin, Avoid avoid) {
    Optional<Policy> policy = policyOf(origin);
    if (policy.isEmpty() || SYSTEM_ONLY.equals(policy.get().practiceMode())) {
      return NextTurnSource.SYSTEM;
    }
    boolean fallback = STUDENT_THEN_SYSTEM.equals(origin.studentKeyMode());
    Evaluation evaluation = evaluate(origin, policy.get(), fallback, avoid);
    if (evaluation.picked()) {
      return sourceOf(evaluation.key());
    }
    return fallback ? NextTurnSource.SYSTEM : NextTurnSource.NONE;
  }

  // Si la key se recuperó o la política cambió desde el turno anterior, gana el estado real y se anota.
  private void annotateChange(ChoiceRequest request, NextTurnSource actual) {
    turns.findPrevious(request.organizationId(), request.studentId(), request.attemptId(), request.turnId())
        .map(TurnCredential::nextTurnSource).filter(expected -> !expected.equals(actual.name()))
        .ifPresent(expected -> LOG.info("Next-turn source changed [expected={}, actual={}]", expected, actual));
  }

  // STUDENT_ONLY sin key que sirva: la razón de la primera que se saltó por su estado, o que falta.
  private static StudentKeyFailure missingReason(Evaluation evaluation) {
    for (Skip skip : evaluation.skips()) {
      if (SUSPENDED.equals(skip.reason())) {
        return StudentKeyFailure.STUDENT_KEY_SUSPENDED;
      }
      if (FAILING.equals(skip.reason()) || QUOTA_COOLDOWN.equals(skip.reason())) {
        return failureOf(skip.key().lastFailureReason());
      }
    }
    return StudentKeyFailure.STUDENT_KEY_REQUIRED;
  }

  private static StudentKeyFailure failureOf(String reason) {
    try {
      return reason == null ? StudentKeyFailure.STUDENT_KEY_INVALID : StudentKeyFailure.valueOf(reason);
    } catch (IllegalArgumentException unknown) {
      return StudentKeyFailure.STUDENT_KEY_INVALID;
    }
  }

  // El sistema atiende el turno: se fijan su credencial, su despliegue y su modelo reales.
  // skipped es null si la cadena de keys no se evaluó (el curso no ofrece la key del alumno).
  private Decision system(ChoiceRequest request, List<SkippedKey> skipped) {
    boolean evaluated = skipped != null;
    CredentialChoice pinned = request.function() == null
        ? new CredentialChoice(Scope.SYSTEM, null, null, null, null, null, skipped, evaluated, request)
        : models.pickSystem(request.function()).map(pick -> new CredentialChoice(Scope.SYSTEM, pick.credentialId(),
            pick.provider(), pick.modelId(), pick.deploymentId(), null, skipped, evaluated, request))
            .orElse(new CredentialChoice(Scope.SYSTEM, null, null, null, null, null, skipped, evaluated, request));
    return new Decision(pinned, null);
  }

  private TurnCredential row(ChoiceRequest request, Decision decision) {
    CredentialChoice choice = decision.choice();
    String skipped = choice.chainEvaluated() ? writeSkipped(choice.skipped()) : null;
    return new TurnCredential(request.organizationId(), request.turnId(), request.studentId(),
        request.courseCohortId(), choice.scope().name(), choice.credentialId(), choice.provider(),
        choice.modelId(), choice.deploymentId(), clock.instant(), request.attemptId(), decision.secretVersion(),
        choice.role(), null, skipped);
  }

  // Pasos siguientes: lo fijado manda, aunque la política o la cadena hayan cambiado. Con la key del
  // alumno, que siga siendo la misma y con el mismo secreto; si no, el turno falla y no pasa al sistema.
  private CredentialChoice fromRow(ChoiceRequest request, TurnCredential row) {
    List<SkippedKey> skipped = readSkipped(row.skippedKeys());
    if (!Scope.STUDENT.name().equals(row.credentialScope())) {
      return new CredentialChoice(Scope.SYSTEM, row.credentialId(), row.provider(), row.modelId(),
          row.deploymentId(), null, skipped, row.skippedKeys() != null, request);
    }
    if (!sameSecret(request, row)) {
      throw StudentKeyException.inTurn(StudentKeyFailure.STUDENT_KEY_CHANGED, nextSource(request, null), skipped);
    }
    return new CredentialChoice(Scope.STUDENT, row.credentialId(), row.provider(), row.modelId(),
        row.deploymentId(), row.keyRole() == null ? ROLE_PRIMARY : row.keyRole(), skipped, true, request);
  }

  private boolean sameSecret(ChoiceRequest request, TurnCredential row) {
    if (row.credentialId() == null || row.provider() == null) {
      return false;
    }
    return keys.find(request.organizationId(), request.studentId(), row.provider())
        .filter(key -> row.credentialId().equals(key.credentialId()))
        .filter(key -> row.secretVersion() == null || row.secretVersion() == key.secretVersion())
        .isPresent();
  }

  private static String writeSkipped(List<SkippedKey> skipped) {
    try {
      return JSON.writeValueAsString(skipped);
    } catch (JsonProcessingException failure) {
      throw new IllegalStateException("No se pudieron serializar las keys salteadas", failure);
    }
  }

  private static List<SkippedKey> readSkipped(String json) {
    if (json == null || json.isBlank()) {
      return List.of();
    }
    try {
      return JSON.readValue(json, SKIPPED_TYPE);
    } catch (JsonProcessingException failure) {
      return List.of();
    }
  }
}
