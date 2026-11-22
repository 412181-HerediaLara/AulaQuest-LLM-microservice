package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyRouting;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyNotAllowedException;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Aísla la revisión pública de key del algoritmo de ejecución y retries. Es
 * también el único control de la key personal de un docente: toda llamada
 * pasa por acá antes de salir al proveedor (decisión del 2026-10-21). */
@Component
public final class GatewayTargetRevision {
  /** Alcance de la key de un alumno. */
  private static final String STUDENT = "STUDENT";
  /** Modo de intento en el que la key del alumno puede salir. */
  private static final String PRACTICE = "PRACTICE";
  /** Catálogo público; null únicamente en constructores históricos. */
  private final ProviderCredentialPort credentials;
  /** Activaciones de la key personal; sin ellas no sale ninguna. */
  private final PersonalKeyRouting personalKeys;
  /** Keys de los alumnos; sin ellas no sale ninguna. */
  private StudentAssistantKeyPort studentKeys;
  /** Organización de la llamada, para la key del alumno. */
  private OrganizationScopeContext organizations;

  /** @param credentialsParam catálogo, sin acceso a secretos */
  public GatewayTargetRevision(ProviderCredentialPort credentialsParam) {
    this(credentialsParam, Optional.empty());
  }

  /** @param credentialsParam catálogo, sin acceso a secretos
   * @param personalKeysParam activaciones de la key personal */
  @Autowired
  public GatewayTargetRevision(ProviderCredentialPort credentialsParam,
      Optional<PersonalKeyRouting> personalKeysParam) {
    credentials = credentialsParam;
    personalKeys = personalKeysParam.orElse(null);
  }

  /** @param studentKeysParam keys de los alumnos
   * @param organizationsParam organización de la llamada */
  @Autowired(required = false)
  void setStudentKeys(StudentAssistantKeyPort studentKeysParam, OrganizationScopeContext organizationsParam) {
    this.studentKeys = studentKeysParam;
    this.organizations = organizationsParam;
  }

  /** @param credentialId key de una llamada
   * @return alcance que se informa al cliente ({@code SYSTEM}, {@code COURSE}
   *     o {@code STUDENT}), o     {@code null} si no se conoce */
  public String scopeLabel(UUID credentialId) {
    if (credentials == null || credentialId == null) {
      return null;
    }
    return credentials.get(credentialId).map(value -> switch (value.scopeName()) {
      case "GLOBAL" -> "SYSTEM";
      default -> value.scopeName();
    }).orElse(null);
  }

  /** Sin el control de key personal: solo para leer el estado de su breaker.
   * @param target destino de una llamada
   * @return el destino con la revisión que le suma la llamada real */
  public GatewayExecutor.Target withRevision(GatewayExecutor.Target target) {
    if (credentials == null || target.credentialId() == null || target.revision() != null) {
      return target;
    }
    String revision = credentials.get(target.credentialId()).map(CredentialRevision::of).orElse(null);
    return new GatewayExecutor.Target(target.function(), target.provider(), target.model(),
        target.credentialId(), revision);
  }

  /** @param <T> resultado
   * @param spec destino de esta ejecución
   * @return snapshot de revisión para el breaker
   * @throws PersonalKeyNotAllowedException si la key es personal y no está
   *     activada para esta llamada */
  public <T> GatewayExecutor.Spec<T> resolve(GatewayExecutor.Spec<T> spec) {
    return prepare(spec).spec();
  }

  /** @param <T> resultado
   * @param spec destino de esta ejecución
   * @param body ejecución con el destino resuelto
   * @return lo que devuelve la ejecución; con key personal, fuera de los
   *     topes y del cobro de la plataforma ({@link PersonalKeyCall}) */
  public <T> T dispatch(GatewayExecutor.Spec<T> spec, Function<GatewayExecutor.Spec<T>, T> body) {
    var prepared = prepare(spec);
    return prepared.personal() ? PersonalKeyCall.with(() -> body.apply(prepared.spec()))
        : body.apply(prepared.spec());
  }

  private <T> Prepared<T> prepare(GatewayExecutor.Spec<T> spec) {
    if (credentials == null || spec.credentialId() == null) {
      return new Prepared<>(spec, false);
    }
    var credential = credentials.get(spec.credentialId());
    var owner = credential.map(ProviderCredentialPort.Credential::ownerUserId).orElse(null);
    boolean personal = owner != null;
    boolean student = credential.map(value -> STUDENT.equals(value.scopeName())).orElse(false);
    if (student && !admitsStudentKey(spec, owner)) {
      throw new PersonalKeyNotAllowedException(spec.function());
    }
    if (personal && !student && (personalKeys == null
        || !personalKeys.admits(spec.attribution(), spec.function(), spec.credentialId(), owner))) {
      throw new PersonalKeyNotAllowedException(spec.function());
    }
    if (spec.target().revision() != null) {
      return new Prepared<>(spec, personal);
    }
    String revision = credential.map(CredentialRevision::of).orElse(null);
    var target = new GatewayExecutor.Target(spec.function(), spec.provider(), spec.model(),
        spec.credentialId(), revision);
    return new Prepared<>(new GatewayExecutor.Spec<>(target, spec.execution(), spec.failure(),
        spec.attribution()), personal);
  }

  // La key de un alumno solo sale para ese alumno, mientras siga siendo su key
  // en esta organización: en el asistente con el tutor o el agente de código, o
  // en su cuaderno con el agente.
  private <T> boolean admitsStudentKey(GatewayExecutor.Spec<T> spec, UUID owner) {
    AiCallAttribution attribution = spec.attribution();
    boolean allowed = attribution != null && owner != null && owner.equals(attribution.userId())
        && (inAssistant(attribution, spec.function()) || inStudentNotebook(attribution, spec.function()));
    if (!allowed || studentKeys == null || organizations == null) {
      return false;
    }
    return organizations.organizationId()
        .map(organization -> studentKeys.ownsCredential(organization, owner, spec.credentialId())).orElse(false);
  }

  private static boolean inAssistant(AiCallAttribution attribution, ModelFunction function) {
    return attribution.domain() == AiCallDomain.ASSISTANT && inPracticeOfPinnedAttempt()
        && (function == ModelFunction.TUTOR || function == ModelFunction.CODE_AGENT);
  }

  // Fail-closed: sin el cuaderno de ese alumno y curso abierto por quien llama,
  // la key no sale; el agente del curso y las menciones usan AGENT sin abrirlo.
  private static boolean inStudentNotebook(AiCallAttribution attribution, ModelFunction function) {
    StudentNotebook notebook = StudentNotebook.ACTIVE.get();
    return function == ModelFunction.AGENT && attribution.domain() == AiCallDomain.AGENT && notebook != null
        && notebook.studentId().equals(attribution.userId())
        && notebook.courseCohortId().equals(attribution.courseCohortId());
  }

  // Fail-closed: sin el intento del turno abierto por quien llama, la key del
  // alumno no sale.
  private static boolean inPracticeOfPinnedAttempt() {
    StudentTurn turn = StudentTurn.ACTIVE.get();
    return turn != null && PRACTICE.equals(turn.attemptMode()) && turn.callAttemptId() != null
        && turn.callAttemptId().equals(turn.pinnedAttemptId());
  }

  // Intento del turno en el que sale una llamada con la key del alumno. Lo
  // abre quien llama alrededor de la invocación; la compuerta lo lee y, sin
  // él, rechaza la key.
  // - attemptMode: modo del intento ({@code PRACTICE} o {@code ASSESSMENT})
  // - callAttemptId: intento que hace la llamada
  // - pinnedAttemptId: intento del turno que fijó la credencial
  public record StudentTurn(String attemptMode, UUID callAttemptId, UUID pinnedAttemptId) {
    /** Turno vigente en este hilo. */
    private static final ThreadLocal<StudentTurn> ACTIVE = new ThreadLocal<>();

    /** @param <T> resultado
     * @param turn intento del turno
     * @param body invocación que usa la key del alumno
     * @return lo que devuelve el cuerpo; el valor previo del hilo se restaura */
    public static <T> T with(StudentTurn turn, Supplier<T> body) {
      StudentTurn previous = ACTIVE.get();
      ACTIVE.set(turn);
      try {
        return body.get();
      } finally {
        if (previous == null) {
          ACTIVE.remove();
        } else {
          ACTIVE.set(previous);
        }
      }
    }
  }

  // Cuaderno del alumno en el que sale una llamada con su key. Lo abre el chat
  // del cuaderno alrededor de la invocación; la compuerta lo lee y, sin él,
  // rechaza la key con el agente.
  // - courseCohortId: curso del cuaderno
  // - studentId: alumno dueño del cuaderno y de la key
  public record StudentNotebook(UUID courseCohortId, UUID studentId) {
    /** Cuaderno vigente en este hilo. */
    private static final ThreadLocal<StudentNotebook> ACTIVE = new ThreadLocal<>();

    /** @param <T> resultado
     * @param notebook curso y alumno del cuaderno
     * @param body invocación que usa la key del alumno
     * @return lo que devuelve el cuerpo; el valor previo del hilo se restaura */
    public static <T> T with(StudentNotebook notebook, Supplier<T> body) {
      StudentNotebook previous = ACTIVE.get();
      ACTIVE.set(notebook);
      try {
        return body.get();
      } finally {
        if (previous == null) {
          ACTIVE.remove();
        } else {
          ACTIVE.set(previous);
        }
      }
    }
  }

  /** Una función con breaker propio suma su nombre a la clave.
   * @param target destino y revisión capturados
   * @return identidad técnica del breaker, sin secretos */
  static String breakerKey(GatewayExecutor.Target target) {
    String normalized = target.provider() == null ? "" : target.provider().toLowerCase(Locale.ROOT);
    String key = target.credentialId() == null ? normalized : normalized + ":" + target.credentialId()
        + (target.revision() == null ? "" : ":" + target.revision());
    return target.function() != null && target.function().ownBreaker()
        ? key + "|" + target.function().name().toLowerCase(Locale.ROOT) : key;
  }

  /** @param <T> resultado
   * @param spec destino resuelto
   * @param personal si sale con la key personal de un docente */
  private record Prepared<T>(GatewayExecutor.Spec<T> spec, boolean personal) { }
}
