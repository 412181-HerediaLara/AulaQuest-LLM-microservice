package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.calibration.TeacherKeyCalibrationScope;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort.ModelCandidate;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CredentialEconomicAvailabilityPort.Suspension;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyActivationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyActivationPort.Activation;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.CredentialEconomicAvailability;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionPolicyContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PracticalGraderAllowedModels;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.TemporalAdjusters;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/** Qué key personal usa una llamada, para el AI Gateway (decisión del
 * 2026-10-21, ampliada el 2026-10-24). El dueño sale de la activación del
 * curso, nunca de un header: para el generador, el docente que hizo el pedido;
 * para los demás usos ({@link PersonalKeyUse#sharedByCourse}), el docente que
 * los activó en el curso (no el alumno que pregunta). */
@Service
public class PersonalKeyRouting {
  /** Motivo de suspensión por saldo agotado en el proveedor. */
  private static final String PROVIDER_ECONOMIC_QUOTA = "PROVIDER_ECONOMIC_QUOTA";
  /** Registro de cuándo una función sale de la key personal por el tope del alumno. */
  private static final Logger LOG = LoggerFactory.getLogger(PersonalKeyRouting.class);

  /** Activaciones por curso. */
  private final PersonalKeyActivationPort activations;
  /** Una key personal solo sale en cursos de su organización. */
  private final PersonalKeyOrganization organizations;
  /** Suspensión de la key por saldo agotado o fallas seguidas, o {@code null}. */
  private CredentialEconomicAvailability availability;
  /** Mismo modelo que el evaluador activo del curso, o {@code null}. */
  private EvaluatorModelEquivalence equivalence;
  /** Política de disponibilidad, ledger y reloj, o {@code null}. */
  private FunctionPolicyContext policyContext;
  /** Models the organization admits for practical grading, or {@code null}. */
  private PracticalGraderAllowedModels graderModels;
  /** Reloj del período del tope por alumno. */
  private Clock clock = Clock.systemUTC();

  /** @param activationsParam activaciones por curso
   * @param organizationsParam organización de las keys y de los cursos */
  public PersonalKeyRouting(PersonalKeyActivationPort activationsParam, PersonalKeyOrganization organizationsParam) {
    this.activations = activationsParam;
    this.organizations = organizationsParam;
  }

  /** @param equivalenceParam regla de "mismo modelo" de los evaluadores */
  @Autowired(required = false)
  void setEquivalence(EvaluatorModelEquivalence equivalenceParam) {
    this.equivalence = equivalenceParam;
  }

  /** @param graderModelsParam models the organization admits for practical grading */
  @Autowired(required = false)
  void setGraderModels(PracticalGraderAllowedModels graderModelsParam) {
    this.graderModels = graderModelsParam;
  }

  /** @param clockParam reloj de los períodos del tope por alumno */
  @Autowired(required = false)
  void setClock(Clock clockParam) {
    this.clock = clockParam;
  }

  /** @param policiesParam política por función y ledger del respaldo */
  @Autowired(required = false)
  void setPolicies(FunctionPolicyContext policiesParam) {
    this.policyContext = policiesParam;
  }

  /** @return política y ledger, o {@code null}: rige el default */
  public FunctionPolicyContext policies() {
    return policyContext;
  }

  /** @param availabilityParam suspensión de las keys personales */
  @Autowired(required = false)
  void setAvailability(CredentialEconomicAvailability availabilityParam) {
    this.availability = availabilityParam;
  }

  /** @param attribution dominio, curso y usuario de la llamada
   * @return el modelo de la key del docente que pidió la generación, si la
   *     activó en ese curso y sigue usable */
  public Optional<ModelCandidate> generator(AiCallAttribution attribution) {
    return resolve(PersonalKeyUse.GENERATOR, attribution);
  }

  /** @param attribution dominio, curso y alumno de la llamada
   * @return el modelo de la key que un docente activó para el tutor del curso,
   *     salvo que el alumno haya llegado a su tope con ella */
  public Optional<ModelCandidate> tutor(AiCallAttribution attribution) {
    return resolve(PersonalKeyUse.TUTOR, attribution);
  }

  /** @param use función de la key personal
   * @param attribution dominio, curso y usuario de la llamada
   * @return el modelo de la key activada para ese uso en el curso, si la
   *     llamada es de ese uso y la key sigue usable; para lo que ven los
   *     alumnos (no el generador de prácticos, S5), salvo que el alumno haya
   *     llegado a su tope con las keys personales */
  public Optional<ModelCandidate> resolve(PersonalKeyUse use, AiCallAttribution attribution) {
    return check(use, attribution, false).candidate();
  }

  /** Lo mismo que {@link #resolve} pero diciendo por qué no hay key usable, y
   * sin tomar por activación la de otra organización (paso 5 del resolver).
   * @param use función de la key personal
   * @param attribution dominio, curso y usuario de la llamada
   * @return el estado de la activación del curso y, si se puede usar, su modelo */
  public KeyCheck inspect(PersonalKeyUse use, AiCallAttribution attribution) {
    return check(use, attribution, true);
  }

  private KeyCheck check(PersonalKeyUse use, AiCallAttribution attribution, boolean enforceOrganization) {
    UUID course = attribution.courseCohortId();
    if (PersonalKeyUse.of(attribution.domain(), use.function()).orElse(null) != use || course == null
        || !use.sharedByCourse() && attribution.userId() == null) {
      return KeyCheck.ABSENT;
    }
    var found = activations.find(course, use, attribution.userId()).filter(Activation::usable)
        .filter(activation -> sameModelWhenEvaluator(use, course, activation));
    if (found.isPresent() && enforceOrganization
        && !organizations.credentialInCourseOrganization(found.get().model().credentialId(), course)) {
      return KeyCheck.ABSENT;
    }
    if (found.isEmpty()) {
      return KeyCheck.ABSENT;
    }
    var activation = found.get();
    var candidate = candidate(activation);
    if (!notSuspended(activation)) {
      return suspended(activation, candidate);
    }
    if (use == PersonalKeyUse.PRACTICAL_GRADER && !gradingAllowed(activation, course)) {
      LOG.info("Teacher key of the practical grader in course {}: its model is outside the organization list", course);
      return new KeyCheck(KeyState.NOT_ALLOWED, candidate, null);
    }
    if (use.visibleToStudents() && capReached(activation, course, attribution.userId())) {
      LOG.info("Key personal de {}: el alumno llegó a su tope en el curso {}; sigue la del sistema",
          use.wire(), course);
      return new KeyCheck(KeyState.STUDENT_CAP, candidate, null);
    }
    return new KeyCheck(KeyState.USABLE, candidate, null);
  }

  // With a list of admitted models, an activation outside it is not used;
  // no list admits any model.
  private boolean gradingAllowed(Activation activation, UUID course) {
    if (graderModels == null) {
      return true;
    }
    var organization = organizations.organizationOfCourse(course);
    var deployment = activation.model().deployment();
    return organization.isEmpty() || graderModels.admits(organization.get(), deployment.provider(),
        deployment.modelId());
  }

  // Dos motivos de suspensión: saldo agotado en el proveedor o fallas seguidas.
  private KeyCheck suspended(Activation activation, ModelCandidate candidate) {
    var suspension = availability == null ? Optional.<Suspension>empty()
        : availability.suspensionOf(activation.model().credentialId());
    var state = suspension.map(Suspension::reason).filter(PROVIDER_ECONOMIC_QUOTA::equals).isPresent()
        ? KeyState.NO_BALANCE : KeyState.SUSPENDED;
    return new KeyCheck(state, candidate, suspension.map(Suspension::until).orElse(null));
  }

  /** Estado de la activación de un uso en un curso. */
  public enum KeyState {
    /** Se puede usar ahora. */
    USABLE,
    /** Suspendida por fallas seguidas. */
    SUSPENDED,
    /** Suspendida porque el proveedor informa que no tiene saldo. */
    NO_BALANCE,
    /** Usable, pero el alumno llegó a su tope con ella. */
    STUDENT_CAP,
    /** Active, but its model is outside the list the organization admits for
     * practical grading. */
    NOT_ALLOWED,
    /** Sin activación utilizable en el curso. */
    ABSENT
  }

  /** @param state estado de la activación
   * @param model modelo y key del docente; {@code null} si no hay activación
   * @param retryAfter fin de la suspensión, o {@code null} */
  public record KeyCheck(KeyState state, ModelCandidate model, Instant retryAfter) {
    /** Sin activación. */
    public static final KeyCheck ABSENT = new KeyCheck(KeyState.ABSENT, null, null);

    /** @return si hay una activación en el curso, esté o no usable */
    public boolean present() {
      return state != KeyState.ABSENT;
    }

    /** @return el modelo solo si se puede usar ahora */
    public Optional<ModelCandidate> candidate() {
      return state == KeyState.USABLE ? Optional.of(model) : Optional.empty();
    }
  }

  /** Control del Gateway: una key personal solo sale en su llamada.
   * @param attribution dominio, curso y usuario de la llamada
   * @param function función con la que se llama
   * @param credentialId key con la que se llama
   * @param owner dueño de la key
   * @return si esa llamada puede usar esa key (nunca de otra organización) */
  public boolean admits(AiCallAttribution attribution, ModelFunction function, UUID credentialId, UUID owner) {
    var use = PersonalKeyUse.of(attribution.domain(), function);
    UUID course = attribution.courseCohortId();
    // C13: la corrida de calibración que paga el docente usa su key antes de
    // tener la activación EVALUATOR, que nace al aprobarla. Solo esa corrida.
    if (function == ModelFunction.EVALUATOR && TeacherKeyCalibrationScope.admits(course, credentialId, owner)) {
      return organizations.credentialInCourseOrganization(credentialId, course);
    }
    if (use.isEmpty() || course == null || credentialId == null || owner == null) {
      return false;
    }
    return organizations.credentialInCourseOrganization(credentialId, course)
        && activations.find(course, use.get(), attribution.userId())
            .filter(a -> owner.equals(a.owner()) && credentialId.equals(a.model().credentialId()))
            .filter(a -> sameModelWhenEvaluator(use.get(), course, a))
            .isPresent();
  }

  // El evaluador usa la key solo si sigue siendo el modelo calibrado del curso
  // (la administración pudo recalibrar después de que el docente la activó).
  // Se revalida también en el guardarraíl del despacho: entre resolver y salir
  // al proveedor puede pasar una recalibración. La suspensión NO se mira acá:
  // "Probar" despacha con la key suspendida justamente para reabrirla.
  private boolean sameModelWhenEvaluator(PersonalKeyUse use, UUID course, Activation activation) {
    return use != PersonalKeyUse.EVALUATOR
        || equivalence != null && equivalence.sameAsActive(course, activation.model().deployment().id());
  }

  // Una key suspendida (saldo agotado o fallas seguidas) no se prueba.
  private boolean notSuspended(Activation activation) {
    return availability == null || availability.permitsPersonal(activation.model().credentialId());
  }

  // Tope por alumno: lo que gastó con las keys personales en lo que ve se
  // identifica por alumno (tutor con el clasificador, @agente y evaluador). Si
  // la activación fijó su propio tope (student_cap_usd), manda ese y se mide en
  // su período; si no, rige la asignación del curso (histórica). Sin tope, sin
  // alumno o en los correctores (su contrato no lleva student_id) no hay tope.
  private boolean capReached(Activation activation, UUID course, UUID student) {
    if (student == null) {
      return false;
    }
    var settings = activation.settings();
    if (settings.hasStudentCap()) {
      return activations.personalKeySpend(course, student, periodStart(settings.studentCapPeriod()))
          .compareTo(settings.studentCapUsd()) >= 0;
    }
    return activations.studentAllocation(course, student)
        .map(allocated -> activations.personalKeySpend(course, student).compareTo(allocated) >= 0)
        .orElse(false);
  }

  // Inicio del período del tope, en UTC: el mes calendario, la semana desde el
  // lunes, o todo el historial del curso ({@code null}).
  private Instant periodStart(String period) {
    var today = clock.instant().atZone(ZoneOffset.UTC).toLocalDate();
    return switch (period) {
      case "MONTH" -> today.withDayOfMonth(1).atStartOfDay(ZoneOffset.UTC).toInstant();
      case "WEEK" -> today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).atStartOfDay(ZoneOffset.UTC)
          .toInstant();
      default -> null;
    };
  }

  private static ModelCandidate candidate(Activation activation) {
    return new ModelCandidate(0, activation.model().deployment(), activation.model().credentialId());
  }
}
