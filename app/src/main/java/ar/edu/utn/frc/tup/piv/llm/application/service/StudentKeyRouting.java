package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.functiongate.FunctionGate;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AssistantTurnCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AssistantTurnCredentialPort.TurnCredential;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort.StoredKey;
import ar.edu.utn.frc.tup.piv.llm.application.service.StudentKeyChain.Avoid;
import ar.edu.utn.frc.tup.piv.llm.application.service.StudentKeyChain.Evaluation;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.NextTurnSource;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.SkippedKey;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentKeyException;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentKeyFailure;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.Assistance;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Credencial que usa cada turno del asistente: key del alumno o del sistema.
 * La cadena se evalúa una sola vez, al empezar el turno, y vale para todos sus
 * pasos; lo que deja una falla para el turno siguiente se guarda con ella. */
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
  /** Log. */
  private static final Logger LOG = LoggerFactory.getLogger(StudentKeyRouting.class);
  /** Keys de los alumnos. */
  private final StudentAssistantKeyPort keys;
  /** Cadena de keys del alumno. */
  private final StudentKeyChain chain;
  /** Credencial fijada por turno. */
  private final AssistantTurnCredentialPort turns;
  /** Modelos: elige el candidato real del sistema cuando el turno sale por él. */
  private final ModelInvocationService models;
  /** Compuerta de función: si rechaza, ninguna key se toca. */
  private final FunctionGate gate;
  /** Reloj. */
  private final Clock clock;

  // Dependencies injected by Spring; package-private because only the
  // container and the tests of this package build it.
  StudentKeyRouting(StudentAssistantKeyPort keysParam, StudentKeyChain chainParam,
      AssistantTurnCredentialPort turnsParam, ModelInvocationService modelsParam, FunctionGate gateParam,
      Clock clockParam) {
    this.keys = keysParam;
    this.chain = chainParam;
    this.turns = turnsParam;
    this.models = modelsParam;
    this.gate = gateParam;
    this.clock = clockParam;
  }

  /** Dueño de la credencial de una llamada. */
  public enum Scope {
    /** Key del sistema (global o del curso). */
    SYSTEM,
    /** Key del alumno. */
    STUDENT
  }

  // - organizationId: organización de la llamada
  // - domain: dominio de la llamada
  // - assistance: nivel del asistente
  // - function: función del modelo
  // - studentId: alumno
  // - attemptId: intento del turno
  // - courseCohortId: curso
  // - attemptMode: modo del intento tal como llegó
  // - studentKeyMode: modo que la práctica congeló
  // - turnId: turno del asistente
  public record ChoiceRequest(UUID organizationId, AiCallDomain domain, Assistance assistance,
      ModelFunction function, UUID studentId, UUID attemptId, UUID courseCohortId, String attemptMode, String studentKeyMode,
      String turnId) { }

  // - scope: dueño de la credencial
  // - credentialId: key del alumno, o la credencial real del sistema que fijó
  //   el turno
  // - provider: proveedor de la key del alumno o del candidato del sistema
  // - modelId: modelo fijado por el curso para la función, o el del turno si
  //   sale el sistema
  // - deploymentId: despliegue que fija el modelo; con el sistema, el que fijó
  //   el turno
  // - role: {@code PRIMARY} o {@code BACKUP} con la key del alumno; {@code
  //   null} con el sistema
  // - skipped: keys que se saltearon al decidir el turno
  // - chainEvaluated: si el curso ofrecía la key del alumno y la cadena se
  //   evaluó para este turno
  // - origin: pedido que originó el turno, {@code null} fuera de la cadena
  public record CredentialChoice(Scope scope, UUID credentialId, String provider, String modelId,
      UUID deploymentId, String role, List<SkippedKey> skipped, boolean chainEvaluated, ChoiceRequest origin) {
    /** Copia defensiva de las keys salteadas. */
    public CredentialChoice {
      if (skipped == null) {
        skipped = List.of();
      }
      skipped = List.copyOf(skipped);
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

    /** @return {@code STUDENT}, {@code STUDENT_BACKUP}, {@code
     *     STUDENT_FALLBACK} u {@code ORG} */
    public String routingReason() {
      if (student()) {
        return ROLE_BACKUP.equals(role) ? "STUDENT_BACKUP" : "STUDENT";
      }
      return chainEvaluated ? "STUDENT_FALLBACK" : "ORG";
    }
  }

  // - source: fuente del turno
  // - provider: proveedor de la key que se usaría, {@code null} con el sistema
  //   o sin fuente
  // - skipped: keys salteadas
  // - unavailableReason: por qué no hay fuente cuando {@code source} es {@code
  //   NONE}
  public record Resolution(NextTurnSource source, String provider, List<SkippedKey> skipped,
      StudentKeyFailure unavailableReason) { }

  /** @param request datos del paso
   * @return la credencial del turno
   * @throws StudentKeyException 424 si el modo exige la key del alumno y
   *     ninguna sirve, o si la key cambió desde que empezó el turno */
  @Transactional
  public CredentialChoice choose(ChoiceRequest request) {
    if (!eligible(request)) {
      return CredentialChoice.system();
    }
    if (request.function() != null) {
      gate.require(new FunctionGate.Request(request.function(), request.organizationId(),
          request.courseCohortId(), request.domain(), FunctionGate.Source.STUDENT));
    }
    // La decisión se serializa por turno: dos pasos concurrentes terminan con
    // la misma elección.
    turns.lockTurn(request.organizationId(), request.studentId(), request.attemptId(), request.turnId());
    var fixed = find(request);
    if (fixed.isEmpty()) {
      turns.insertIfAbsent(row(request, decide(request)));
      fixed = find(request);
    }
    return fixed.map(row -> fromRow(request, row)).orElse(CredentialChoice.system());
  }

  /** Intento con el que quedó fijado el turno en su fila, no el que trae el
   * pedido: es lo que la compuerta compara con el intento de la llamada.
   * @param choice credencial elegida para el turno
   * @return el intento persistido, o vacío si el turno no tiene fila (la key
   *     del alumno no sale) */
  @Transactional(readOnly = true)
  public Optional<UUID> pinnedAttemptId(CredentialChoice choice) {
    ChoiceRequest origin = choice.origin();
    return origin == null ? Optional.empty() : find(origin).map(TurnCredential::attemptId);
  }

  /** Qué usaría hoy un turno nuevo de este alumno, sin escribir nada ni tocar
   * el estado de ninguna key. Lo usan las vistas por curso.
   * @param request datos del turno hipotético
   * @return la fuente del turno, las keys que se saltearían y el proveedor de
   *     la key elegida */
  @Transactional(readOnly = true)
  public Resolution resolve(ChoiceRequest request) {
    boolean fallback = StudentKeyChain.fallback(request);
    Optional<Evaluation> found = chain.evaluate(request, chain.previousAvoid(request));
    if (found.isEmpty()) {
      return new Resolution(NextTurnSource.SYSTEM, null, List.of(), null);
    }
    Evaluation evaluation = found.get();
    if (evaluation.picked()) {
      return new Resolution(StudentKeyChain.sourceOf(evaluation.key()), evaluation.pin().provider(),
          evaluation.skipped(), null);
    }
    return new Resolution(fallback ? NextTurnSource.SYSTEM : NextTurnSource.NONE, null, evaluation.skipped(),
        fallback ? null : evaluation.missingReason());
  }

  /** Si el paso saldría con la key del alumno, sin escribir nada: un turno ya
   * fijado manda (como en {@code choose}); uno nuevo, lo que resolvería hoy.
   * @param request datos del paso
   * @return si el paso es elegible y le toca su key
   * @throws StudentKeyException 424 si el modo exige la key del alumno y
   *     ninguna sirve */
  @Transactional(readOnly = true)
  public boolean offersStudentKey(ChoiceRequest request) {
    return eligible(request) && find(request).map(row -> Scope.STUDENT.name().equals(row.credentialScope()))
        .orElseGet(() -> StudentKeyChain.ownKeyOrFail(resolve(request)));
  }

  /** La key sirvió: queda activa y con su último uso, salvo que otro paso del
   * mismo turno ya la haya dado por fallida: esa falla manda y es la que el
   * turno siguiente respeta.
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

  /** Solo la falla del proveedor cuenta contra la key del alumno. Un error
   * interno, un tope de presupuesto, el guardrail, una cancelación o la
   * compuerta de la función no la marcan ni suman a su racha.
   * @param failure lo que falló al llamar con la key del alumno
   * @return si en su cadena de causas hay una falla del proveedor */
  public static boolean providerFault(Throwable failure) {
    return StudentKeyFailure.providerFault(failure);
  }

  /** La key falló en el turno: se anota, se guarda qué usará el turno
   * siguiente y el paso responde con la razón, bajo el lock del turno.
   * @param choice credencial usada
   * @param failure falla del proveedor (véase {@link #providerFault})
   * @return el error 424 del paso
   * @throws IllegalArgumentException si la falla no es del proveedor */
  @Transactional
  public StudentKeyException failed(CredentialChoice choice, RuntimeException failure) {
    if (!providerFault(failure)) {
      throw new IllegalArgumentException("Solo la falla del proveedor se anota contra la key del alumno");
    }
    StudentKeyFailure reason = reasonOf(failure);
    ChoiceRequest origin = choice.origin();
    turns.lockTurn(origin.organizationId(), origin.studentId(), origin.attemptId(), origin.turnId());
    Optional<TurnCredential> recorded = failureOf(origin);
    if (recorded.isPresent()) {
      // Otro paso del mismo turno ya falló: la key no se vuelve a contar y la
      // fuente es la misma.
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
    NextTurnSource next = chain.nextSource(origin, new Avoid(choice.credentialId(), version));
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
    return StudentKeyFailure.of(failure);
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

  // Lo decidido en el primer paso del turno y la versión del secreto de la key
  // con la que empezó.
  private record Decision(CredentialChoice choice, Integer secretVersion) { }

  // Primer paso del turno: la política vigente, el estado de las keys y el
  // turno anterior deciden.
  private Decision decide(ChoiceRequest request) {
    Optional<Evaluation> found = chain.evaluate(request, chain.previousAvoid(request));
    if (found.isEmpty()) {
      return system(request, null);
    }
    Evaluation evaluation = found.get();
    boolean fallback = StudentKeyChain.fallback(request);
    if (evaluation.picked()) {
      StoredKey key = evaluation.key();
      annotateChange(request, StudentKeyChain.sourceOf(key));
      return new Decision(new CredentialChoice(Scope.STUDENT, key.credentialId(), evaluation.pin().provider(),
          evaluation.pin().modelId(), evaluation.pin().deploymentId(), StudentKeyChain.roleOf(key),
          evaluation.skipped(), true, request), key.secretVersion());
    }
    annotateChange(request, fallback ? NextTurnSource.SYSTEM : NextTurnSource.NONE);
    if (fallback) {
      return system(request, evaluation.skipped());
    }
    throw StudentKeyException.inTurn(evaluation.missingReason(), NextTurnSource.NONE, evaluation.skipped());
  }

  // Si la key se recuperó o la política cambió desde el turno anterior, gana
  // el estado real y se anota.
  private void annotateChange(ChoiceRequest request, NextTurnSource actual) {
    turns.findPrevious(request.organizationId(), request.studentId(), request.attemptId(), request.turnId())
        .map(TurnCredential::nextTurnSource).filter(expected -> !expected.equals(actual.name()))
        .ifPresent(expected -> LOG.info("Next-turn source changed [expected={}, actual={}]", expected, actual));
  }

  // El sistema atiende el turno: se fijan su credencial, su despliegue y su
  // modelo reales. skipped es null si la cadena de keys no se evaluó (el curso
  // no ofrece la key del alumno).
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
    String skipped = choice.chainEvaluated() ? SkippedKeysCodec.write(choice.skipped()) : null;
    return new TurnCredential(request.organizationId(), request.turnId(), request.studentId(),
        request.courseCohortId(), choice.scope().name(), choice.credentialId(), choice.provider(),
        choice.modelId(), choice.deploymentId(), clock.instant(), request.attemptId(), decision.secretVersion(),
        choice.role(), null, skipped);
  }

  // Pasos siguientes: lo fijado manda, aunque la política o la cadena hayan
  // cambiado. Con la key del alumno, que siga siendo la misma y con el mismo
  // secreto; si no, el turno falla y no pasa al sistema.
  private CredentialChoice fromRow(ChoiceRequest request, TurnCredential row) {
    List<SkippedKey> skipped = SkippedKeysCodec.read(row.skippedKeys());
    if (!Scope.STUDENT.name().equals(row.credentialScope())) {
      return new CredentialChoice(Scope.SYSTEM, row.credentialId(), row.provider(), row.modelId(),
          row.deploymentId(), null, skipped, row.skippedKeys() != null, request);
    }
    if (!sameSecret(request, row)) {
      throw StudentKeyException.inTurn(StudentKeyFailure.STUDENT_KEY_CHANGED, chain.nextSource(request, null), skipped);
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
}
