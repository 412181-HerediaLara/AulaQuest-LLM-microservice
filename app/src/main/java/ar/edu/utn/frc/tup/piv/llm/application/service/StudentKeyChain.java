package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.AssistantTurnCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort.FunctionPin;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort.Policy;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort.ModelRetention;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort.StoredKey;
import ar.edu.utn.frc.tup.piv.llm.application.service.StudentKeyRouting.ChoiceRequest;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.NextTurnSource;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.SkippedKey;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentKeyCatalog;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentKeyException;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentKeyFailure;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentKeySettingsService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.Assistance;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Cadena de keys del alumno: recorre sus keys en el orden que él puso, aplica
 * los filtros del curso y el estado de cada key, y dice cuál entra y qué se
 * saltea. No escribe nada. */
@Component
class StudentKeyChain {
  /** Motivo de salto: el curso no tiene ninguna fila de ese proveedor. */
  static final String PROVIDER_NOT_ADMITTED = "provider_not_admitted";
  /** Motivo de salto: sin modelo fijado y habilitado para la función del nivel. */
  static final String NO_MODEL_FOR_FUNCTION = "no_model_for_function";
  /** Motivo de salto: el modelo fijado no tiene una retención conocida y el ADMIN
   * no lo aceptó para ASISTIDO y AGENTE (solo atiende al tutor socrático). */
  static final String RETENTION_NOT_ALLOWED = "retention_not_allowed";
  /** Motivo de salto: la key está suspendida. */
  static final String SUSPENDED = "suspended";
  /** Motivo de salto: la key falló y no se vuelve a probar sola. */
  static final String FAILING = "failing";
  /** Motivo de salto: la key no tiene cuota y la espera no venció. */
  static final String QUOTA_COOLDOWN = "quota_cooldown";
  /** Modo sin key del alumno. */
  private static final String SYSTEM_ONLY = "SYSTEM_ONLY";
  /** Razón con la que una key sin cuota queda en espera. */
  private static final String QUOTA_REASON = StudentKeyFailure.STUDENT_KEY_QUOTA.name();
  /** Espera que rige si la configuración no trae otra. */
  private static final Duration DEFAULT_COOLDOWN = Duration.ofHours(1);

  /** Keys de los alumnos. */
  private final StudentAssistantKeyPort keys;
  /** Política de los cursos. */
  private final CourseStudentKeyPolicyPort policies;
  /** Credencial fijada por turno. */
  private final AssistantTurnCredentialPort turns;
  /** Proveedores que la configuración admite hoy. */
  private final StudentKeyCatalog catalog;
  /** Interruptor de las keys de alumnos de la organización. */
  private final StudentKeySettingsService settings;
  /** Reloj. */
  private final Clock clock;
  /** Espera antes de reintentar una key que falló por cuota. */
  private final Duration quotaCooldown;

  // Dependencies injected by Spring; package-private because only the
  // container and the tests of this package build it.
  StudentKeyChain(StudentAssistantKeyPort keysParam, CourseStudentKeyPolicyPort policiesParam,
      AssistantTurnCredentialPort turnsParam, StudentKeyCatalog catalogParam,
      StudentKeySettingsService settingsParam, Clock clockParam,
      @Value("${llm.student-keys.quota-cooldown:PT1H}") Duration cooldownParam) {
    this.keys = keysParam;
    this.policies = policiesParam;
    this.turns = turnsParam;
    this.catalog = catalogParam;
    this.settings = settingsParam;
    this.clock = clockParam;
    this.quotaCooldown = cooldownParam == null ? DEFAULT_COOLDOWN : cooldownParam;
  }

  // Key que el turno anterior dio por fallida y que el siguiente evita
  // mientras no se haya recuperado.
  record Avoid(UUID credentialId, Integer secretVersion) { }

  // Una key que no entró en la cadena y por qué.
  record Skip(StoredKey key, String reason) {
    SkippedKey publicForm() {
      return new SkippedKey(key.provider(), reason);
    }
  }

  // Resultado de recorrer la cadena: la key elegida con su modelo, o ninguna,
  // y lo que se salteó.
  record Evaluation(StoredKey key, FunctionPin pin, List<Skip> skips) {
    boolean picked() {
      return key != null;
    }

    List<SkippedKey> skipped() {
      return skips.stream().map(Skip::publicForm).toList();
    }

    // STUDENT_ONLY sin key que sirva: la razón de la primera que se saltó por
    // su estado, o que falta.
    StudentKeyFailure missingReason() {
      for (Skip skip : skips) {
        if (SUSPENDED.equals(skip.reason())) {
          return StudentKeyFailure.STUDENT_KEY_SUSPENDED;
        }
        if (FAILING.equals(skip.reason()) || QUOTA_COOLDOWN.equals(skip.reason())) {
          return failureOf(skip.key().lastFailureReason());
        }
        if (RETENTION_NOT_ALLOWED.equals(skip.reason())) {
          return StudentKeyFailure.STUDENT_KEY_RETENTION_NOT_ALLOWED;
        }
      }
      return StudentKeyFailure.STUDENT_KEY_REQUIRED;
    }
  }

  /** @param request datos del turno
   * @return si el modo cae a la key del sistema cuando la del alumno no sirve */
  static boolean fallback(ChoiceRequest request) {
    return StudentKeyRouting.STUDENT_THEN_SYSTEM.equals(request.studentKeyMode());
  }

  /** @param key key elegida
   * @return {@code PRIMARY} o {@code BACKUP} según su prioridad */
  static String roleOf(StoredKey key) {
    return key.priority() <= 1 ? StudentKeyRouting.ROLE_PRIMARY : StudentKeyRouting.ROLE_BACKUP;
  }

  /** @param key key elegida
   * @return la fuente del turno que sale con esa key */
  static NextTurnSource sourceOf(StoredKey key) {
    return StudentKeyRouting.ROLE_PRIMARY.equals(roleOf(key))
        ? NextTurnSource.STUDENT_PRIMARY : NextTurnSource.STUDENT_BACKUP;
  }

  /** @param resolution lo que resolvería hoy un turno nuevo
   * @return si ese turno sale con una key del alumno
   * @throws StudentKeyException 424 si el modo exige la key y ninguna sirve */
  static boolean ownKeyOrFail(StudentKeyRouting.Resolution resolution) {
    if (resolution.source() == NextTurnSource.NONE) {
      throw StudentKeyException.inTurn(resolution.unavailableReason(), NextTurnSource.NONE, resolution.skipped());
    }
    return resolution.source() == NextTurnSource.STUDENT_PRIMARY
        || resolution.source() == NextTurnSource.STUDENT_BACKUP;
  }

  /** Recorre las keys en el orden del alumno y devuelve la primera que entra.
   * La key que el turno anterior dio por fallida va al final: solo se
   * reintenta si el modo exige la key del alumno y no hay otra.
   * @param request datos del turno
   * @param avoid key que el turno anterior dio por fallida, o {@code null}
   * @return la evaluación, o vacío si el curso no ofrece la key del alumno */
  Optional<Evaluation> evaluate(ChoiceRequest request, Avoid avoid) {
    if (request.assistance() == Assistance.SOCRATIC_TUTOR || !settings.studentKeysOn(request.organizationId())) {
      return Optional.empty();
    }
    Optional<Policy> policy = policyOf(request);
    if (policy.isEmpty() || SYSTEM_ONLY.equals(policy.get().practiceMode())) {
      return Optional.empty();
    }
    return Optional.of(walk(request, policy.get(), fallback(request), avoid));
  }

  /** @param request datos del turno
   * @return la key que el turno anterior del intento dio por fallida, si la hubo */
  Avoid previousAvoid(ChoiceRequest request) {
    if (request.attemptId() == null || request.turnId() == null) {
      return null;
    }
    return turns.findPrevious(request.organizationId(), request.studentId(), request.attemptId(), request.turnId())
        .filter(row -> row.nextTurnSource() != null
            && StudentKeyRouting.Scope.STUDENT.name().equals(row.credentialScope()) && row.credentialId() != null)
        .map(row -> new Avoid(row.credentialId(), row.secretVersion())).orElse(null);
  }

  /** Lo que el turno siguiente usaría, con la misma regla con la que ese turno
   * va a elegir.
   * @param origin turno que termina
   * @param avoid key que acaba de fallar, o {@code null}
   * @return la fuente del turno siguiente */
  NextTurnSource nextSource(ChoiceRequest origin, Avoid avoid) {
    Optional<Evaluation> evaluation = evaluate(origin, avoid);
    if (evaluation.isEmpty()) {
      return NextTurnSource.SYSTEM;
    }
    if (evaluation.get().picked()) {
      return sourceOf(evaluation.get().key());
    }
    return fallback(origin) ? NextTurnSource.SYSTEM : NextTurnSource.NONE;
  }

  private Optional<Policy> policyOf(ChoiceRequest request) {
    return request.courseCohortId() == null ? Optional.empty()
        : policies.find(request.organizationId(), request.courseCohortId());
  }

  private Evaluation walk(ChoiceRequest request, Policy policy, boolean fallback, Avoid avoid) {
    List<StoredKey> stored = keys.list(request.organizationId(), request.studentId());
    String function = CourseStudentKeyPolicyPort.CODE_AGENT;
    // Un proveedor quitado de la lista admitida deja sin uso las keys guardadas
    // aunque el curso lo tenga fijado.
    Set<String> operative = Set.copyOf(catalog.admittedIds(request.organizationId(),
        request.courseCohortId() == null ? List.of() : List.of(request.courseCohortId())));
    List<FunctionPin> functionPins = policy.pins().stream()
        .filter(candidate -> candidate.function().equals(function)).toList();
    Set<String> admitted = policy.pins().stream().map(FunctionPin::provider).filter(operative::contains)
        .collect(Collectors.toSet());
    Set<UUID> enabled = stored.isEmpty() ? Set.of() : keys.enabledDeployments(request.organizationId(), function,
        functionPins.stream().map(FunctionPin::deploymentId).toList());
    Map<UUID, ModelRetention> retention = stored.isEmpty() || !CourseStudentKeyPolicyPort.CODE_AGENT.equals(function)
        ? Map.of() : keys.retentionOf(request.organizationId(),
            functionPins.stream().map(FunctionPin::deploymentId).toList());
    Instant retryBefore = clock.instant().minus(quotaCooldown);
    List<Skip> skips = new ArrayList<>();
    Evaluation avoided = null;
    for (StoredKey key : stored) {
      Optional<FunctionPin> pin = StudentKeyModelPicker.pickModel(functionPins, key.provider(), function,
          enabled, null);
      String reason = skipReason(key, admitted, pin, enabled, retryBefore)
          .orElseGet(() -> retentionReason(function, pin.get(), retention));
      if (reason != null) {
        skips.add(skipOf(key, reason));
      } else if (isAvoided(key, avoid)) {
        avoided = avoided == null ? deferred(key, pin.get()) : avoided;
      } else {
        return new Evaluation(key, pin.get(), skips);
      }
    }
    if (avoided != null && !fallback) {
      return new Evaluation(avoided.key(), avoided.pin(), skips);
    }
    return new Evaluation(null, null, skips);
  }

  private static Skip skipOf(StoredKey key, String reason) {
    return new Skip(key, reason);
  }

  private static Evaluation deferred(StoredKey key, FunctionPin pin) {
    return new Evaluation(key, pin, List.of());
  }

  private static boolean isAvoided(StoredKey key, Avoid avoid) {
    return avoid != null && key.credentialId().equals(avoid.credentialId()) && key.consecutiveFailures() > 0
        && (avoid.secretVersion() == null || avoid.secretVersion() == key.secretVersion());
  }

  // Los tres filtros del curso (proveedor admitido, modelo fijado, modelo
  // habilitado) y después el estado de la key. Devuelve null si la key entra.
  private static Optional<String> skipReason(StoredKey key, Set<String> admitted, Optional<FunctionPin> pin,
      Set<UUID> enabled, Instant retryBefore) {
    if (!admitted.contains(key.provider())) {
      return Optional.of(PROVIDER_NOT_ADMITTED);
    }
    if (pin.isEmpty() || !enabled.contains(pin.get().deploymentId())) {
      return Optional.of(NO_MODEL_FOR_FUNCTION);
    }
    if (StudentAssistantKeyPort.SUSPENDED.equals(key.status())) {
      return Optional.of(SUSPENDED);
    }
    if (StudentAssistantKeyPort.ACTIVE.equals(key.status())) {
      return Optional.empty();
    }
    if (!QUOTA_REASON.equals(key.lastFailureReason())) {
      return Optional.of(FAILING);
    }
    boolean waited = key.lastFailureAt() != null && !key.lastFailureAt().isAfter(retryBefore);
    return waited ? Optional.empty() : Optional.of(QUOTA_COOLDOWN);
  }

  // Un modelo cuya retención no se conoce (o el dueño de la key podría ver) solo
  // atiende al tutor socrático, salvo que el ADMIN lo haya aceptado para ASISTIDO
  // y AGENTE. Sin dato de retención se trata como desconocida.
  private static String retentionReason(String function, FunctionPin pin, Map<UUID, ModelRetention> retention) {
    if (!CourseStudentKeyPolicyPort.CODE_AGENT.equals(function)) {
      return null;
    }
    ModelRetention found = retention.get(pin.deploymentId());
    return found != null && found.assistedAllowed() ? null : RETENTION_NOT_ALLOWED;
  }

  private static StudentKeyFailure failureOf(String reason) {
    try {
      return reason == null ? StudentKeyFailure.STUDENT_KEY_INVALID : StudentKeyFailure.valueOf(reason);
    } catch (IllegalArgumentException unknown) {
      return StudentKeyFailure.STUDENT_KEY_INVALID;
    }
  }
}
