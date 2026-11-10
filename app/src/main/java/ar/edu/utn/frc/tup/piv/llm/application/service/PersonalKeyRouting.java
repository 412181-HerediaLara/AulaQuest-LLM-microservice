package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort.ModelCandidate;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyActivationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyActivationPort.Activation;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.CredentialEconomicAvailability;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionPolicyContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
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
  private FunctionPolicyContext policies;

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

  /** @param policiesParam política por función y ledger del respaldo */
  @Autowired(required = false)
  void setPolicies(FunctionPolicyContext policiesParam) {
    this.policies = policiesParam;
  }

  /** @return la política que el resolver aplica, o {@code null} si no hay (rige el default) */
  public FunctionPolicyContext policies() {
    return policies;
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
    UUID course = attribution.courseCohortId();
    if (PersonalKeyUse.of(attribution.domain(), use.function()).orElse(null) != use || course == null
        || !use.sharedByCourse() && attribution.userId() == null) {
      return Optional.empty();
    }
    var activation = activations.find(course, use, attribution.userId()).filter(Activation::usable)
        .filter(this::notSuspended).filter(found -> sameModelWhenEvaluator(use, course, found));
    if (activation.isPresent() && use.visibleToStudents() && capReached(course, attribution.userId())) {
      LOG.info("Key personal de {}: el alumno llegó a su tope en el curso {}; sigue la del sistema",
          use.wire(), course);
      return Optional.empty();
    }
    return activation.map(PersonalKeyRouting::candidate);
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
  // identifica por alumno (tutor con el clasificador, @agente y evaluador) no
  // puede superar su asignación del curso. Sin asignación, sin alumno o en los
  // correctores (su contrato no lleva student_id) no hay tope.
  private boolean capReached(UUID course, UUID student) {
    return student != null && activations.studentAllocation(course, student)
        .map(allocated -> activations.personalKeySpend(course, student).compareTo(allocated) >= 0)
        .orElse(false);
  }

  private static ModelCandidate candidate(Activation activation) {
    return new ModelCandidate(0, activation.model().deployment(), activation.model().credentialId());
  }
}
