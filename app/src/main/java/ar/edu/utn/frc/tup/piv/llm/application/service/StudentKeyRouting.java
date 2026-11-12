package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.AssistantTurnCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AssistantTurnCredentialPort.TurnCredential;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort.PinnedModel;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort.Policy;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort.StoredKey;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort.UsableKey;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentKeyException;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentKeyFailure;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.Assistance;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Qué credencial usa cada turno del asistente: la key del alumno o la del
 * sistema. La key del alumno solo entra en práctica, con el modo que la
 * práctica congeló y mientras el curso lo permita; la elección queda fija para
 * todo el turno. Sin ninguna de esas condiciones el camino es el de siempre y
 * no se escribe nada. */
@Component
public class StudentKeyRouting {
  /** Único modo de intento que admite la key del alumno. */
  private static final String PRACTICE = "PRACTICE";
  /** Modo que cae a la key del sistema si la del alumno no sirve. */
  public static final String STUDENT_THEN_SYSTEM = "STUDENT_THEN_SYSTEM";
  /** Modo que exige la key del alumno. */
  public static final String STUDENT_ONLY = "STUDENT_ONLY";
  /** Modo sin key del alumno. */
  private static final String SYSTEM_ONLY = "SYSTEM_ONLY";
  /** Profundidad máxima de la cadena de causas que se recorre. */
  private static final int MAX_CAUSES = 16;
  /** Espera que rige si la configuración no trae otra. */
  private static final Duration DEFAULT_COOLDOWN = Duration.ofHours(1);
  /** Elección sin key del alumno: el camino de siempre. */
  private static final CredentialChoice SYSTEM = new CredentialChoice(Scope.SYSTEM, null, null, null, null, false);

  /** Keys de los alumnos. */
  private final StudentAssistantKeyPort keys;
  /** Política de los cursos. */
  private final CourseStudentKeyPolicyPort policies;
  /** Credencial fijada por turno. */
  private final AssistantTurnCredentialPort turns;
  /** Reloj. */
  private final Clock clock;
  /** Espera antes de reintentar una key que falló por cuota. */
  private final Duration quotaCooldown;

  /** @param keysParam keys de los alumnos
   * @param policiesParam política de los cursos
   * @param turnsParam credencial fijada por turno
   * @param clockParam reloj
   * @param cooldownParam espera de una key sin cuota */
  public StudentKeyRouting(StudentAssistantKeyPort keysParam, CourseStudentKeyPolicyPort policiesParam,
      AssistantTurnCredentialPort turnsParam, Clock clockParam,
      @Value("${llm.student-keys.quota-cooldown:PT1H}") Duration cooldownParam) {
    this.keys = keysParam;
    this.policies = policiesParam;
    this.turns = turnsParam;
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
   * @param courseCohortId curso
   * @param attemptMode modo del intento tal como llegó
   * @param studentKeyMode modo que la práctica congeló
   * @param turnId turno del asistente */
  public record ChoiceRequest(UUID organizationId, AiCallDomain domain, Assistance assistance,
      ModelFunction function, UUID studentId, UUID courseCohortId, String attemptMode, String studentKeyMode,
      String turnId) { }

  /** @param scope dueño de la credencial
   * @param credentialId key del alumno, o {@code null} con la del sistema
   * @param provider proveedor de la key del alumno
   * @param modelId modelo fijado por el curso
   * @param deploymentId despliegue del sistema que fija el modelo
   * @param fallbackNextTurn si una falla de la key deja al próximo turno caer al sistema */
  public record CredentialChoice(Scope scope, UUID credentialId, String provider, String modelId,
      UUID deploymentId, boolean fallbackNextTurn) {
    /** @return si la llamada sale con la key del alumno */
    public boolean student() {
      return scope == Scope.STUDENT;
    }
  }

  /** @param request datos del paso
   * @return la credencial del turno
   * @throws StudentKeyException 424 si el modo exige la key del alumno y no sirve */
  public CredentialChoice choose(ChoiceRequest request) {
    if (!eligible(request)) {
      return SYSTEM;
    }
    boolean fallback = STUDENT_THEN_SYSTEM.equals(request.studentKeyMode());
    var fixed = turns.find(request.organizationId(), request.studentId(), request.turnId());
    if (fixed.isEmpty()) {
      CredentialChoice decided = decide(request, fallback);
      turns.insertIfAbsent(row(request, decided));
      fixed = turns.find(request.organizationId(), request.studentId(), request.turnId());
    }
    return fixed.map(row -> fromRow(request, row, fallback)).orElse(SYSTEM);
  }

  /** La key sirvió: queda activa y con su último uso.
   * @param choice credencial usada */
  public void succeeded(CredentialChoice choice) {
    keys.markActive(choice.credentialId());
    keys.touchLastUsed(choice.credentialId(), clock.instant());
  }

  /** La key falló en el turno: se anota y el paso responde con la razón.
   * @param choice credencial usada
   * @param failure lo que falló
   * @return el error 424 del paso */
  public StudentKeyException failed(CredentialChoice choice, RuntimeException failure) {
    StudentKeyFailure reason = reasonOf(failure);
    Instant now = clock.instant();
    if (reason == StudentKeyFailure.STUDENT_KEY_FAILED) {
      keys.recordFailure(choice.credentialId(), reason.name(), now);
    } else {
      keys.markFailing(choice.credentialId(), reason.name(), now);
    }
    return StudentKeyException.inTurn(reason, choice.fallbackNextTurn());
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
    boolean assisted = request.assistance() == Assistance.ASSISTED || request.assistance() == Assistance.AGENT;
    boolean mode = STUDENT_THEN_SYSTEM.equals(request.studentKeyMode())
        || STUDENT_ONLY.equals(request.studentKeyMode());
    return request.domain() == AiCallDomain.ASSISTANT && assisted && PRACTICE.equals(request.attemptMode())
        && request.turnId() != null && !request.turnId().isBlank() && mode
        && request.organizationId() != null && request.studentId() != null;
  }

  // Primer paso del turno: la política vigente y la key del alumno deciden.
  private CredentialChoice decide(ChoiceRequest request, boolean fallback) {
    Optional<Policy> policy = request.courseCohortId() == null ? Optional.empty()
        : policies.find(request.organizationId(), request.courseCohortId());
    if (policy.isEmpty() || SYSTEM_ONLY.equals(policy.get().practiceMode()) || policy.get().models().isEmpty()) {
      return SYSTEM;
    }
    Instant retryBefore = clock.instant().minus(quotaCooldown);
    for (PinnedModel model : policy.get().models()) {
      Optional<UsableKey> usable = keys.findUsable(request.organizationId(), request.studentId(),
          List.of(model.provider()), retryBefore);
      if (usable.isPresent()) {
        return new CredentialChoice(Scope.STUDENT, usable.get().credentialId(), model.provider(), model.modelId(),
            model.deploymentId(), fallback);
      }
    }
    if (fallback) {
      return SYSTEM;
    }
    throw StudentKeyException.inTurn(missingReason(request, policy.get().models()), false);
  }

  // STUDENT_ONLY sin key que sirva: no hay key de ningún proveedor del curso, o
  // la razón con la que falló la primera.
  private StudentKeyFailure missingReason(ChoiceRequest request, List<PinnedModel> models) {
    List<StoredKey> stored = keys.list(request.organizationId(), request.studentId());
    for (PinnedModel model : models) {
      Optional<StoredKey> key = stored.stream().filter(value -> model.provider().equals(value.provider()))
          .findFirst();
      if (key.isPresent()) {
        return failureOf(key.get().lastFailureReason());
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

  private TurnCredential row(ChoiceRequest request, CredentialChoice choice) {
    return new TurnCredential(request.organizationId(), request.turnId(), request.studentId(),
        request.courseCohortId(), choice.scope().name(), choice.credentialId(), choice.provider(),
        choice.modelId(), choice.deploymentId(), clock.instant());
  }

  // Pasos siguientes: lo fijado manda, aunque la política o la key hayan cambiado.
  private CredentialChoice fromRow(ChoiceRequest request, TurnCredential row, boolean fallback) {
    if (!Scope.STUDENT.name().equals(row.credentialScope())) {
      return SYSTEM;
    }
    boolean present = row.credentialId() != null
        && keys.ownsCredential(request.organizationId(), request.studentId(), row.credentialId());
    if (!present) {
      throw StudentKeyException.inTurn(StudentKeyFailure.STUDENT_KEY_REQUIRED, fallback);
    }
    return new CredentialChoice(Scope.STUDENT, row.credentialId(), row.provider(), row.modelId(),
        row.deploymentId(), fallback);
  }
}
