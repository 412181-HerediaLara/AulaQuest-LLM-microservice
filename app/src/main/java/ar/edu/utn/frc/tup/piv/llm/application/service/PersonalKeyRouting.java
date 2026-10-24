package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort.ModelCandidate;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyActivationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyActivationPort.Activation;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** Qué key personal usa una llamada, para el AI Gateway (decisión del
 * 2026-10-21). El dueño sale de la activación del curso, nunca de un header:
 * para el generador, el docente que hizo el pedido; para el tutor, el docente
 * que lo activó en el curso (no el alumno que pregunta). */
@Service
public class PersonalKeyRouting {
  /** Registro de cuándo el tutor deja la key personal por el tope del alumno. */
  private static final Logger LOG = LoggerFactory.getLogger(PersonalKeyRouting.class);

  /** Activaciones por curso. */
  private final PersonalKeyActivationPort activations;

  /** @param activationsParam activaciones por curso */
  public PersonalKeyRouting(PersonalKeyActivationPort activationsParam) {
    this.activations = activationsParam;
  }

  /** @param attribution dominio, curso y usuario de la llamada
   * @return el modelo de la key del docente que pidió la generación, si la
   *     activó en ese curso y sigue usable */
  public Optional<ModelCandidate> generator(AiCallAttribution attribution) {
    if (PersonalKeyUse.of(attribution.domain(), ModelFunction.GENERATOR).orElse(null) != PersonalKeyUse.GENERATOR
        || attribution.courseCohortId() == null || attribution.userId() == null) {
      return Optional.empty();
    }
    return activations.generator(attribution.courseCohortId(), attribution.userId())
        .filter(Activation::usable).map(PersonalKeyRouting::candidate);
  }

  /** @param attribution dominio, curso y alumno de la llamada
   * @return el modelo de la key que un docente activó para el tutor del curso,
   *     salvo que el alumno haya llegado a su tope con ella */
  public Optional<ModelCandidate> tutor(AiCallAttribution attribution) {
    if (PersonalKeyUse.of(attribution.domain(), ModelFunction.TUTOR).orElse(null) != PersonalKeyUse.TUTOR
        || attribution.courseCohortId() == null) {
      return Optional.empty();
    }
    var activation = activations.tutor(attribution.courseCohortId()).filter(Activation::usable);
    if (activation.isPresent() && capReached(attribution.courseCohortId(), attribution.userId())) {
      LOG.info("Tutor con key personal: el alumno llegó a su tope en el curso {}; sigue el del sistema",
          attribution.courseCohortId());
      return Optional.empty();
    }
    return activation.map(PersonalKeyRouting::candidate);
  }

  /** Control del Gateway: una key personal solo sale en la llamada para la que
   * está activada.
   * @param attribution dominio, curso y usuario de la llamada
   * @param function función con la que se va a llamar
   * @param credentialId key con la que se va a llamar
   * @param owner dueño de la key
   * @return si esa llamada puede usar esa key */
  public boolean admits(AiCallAttribution attribution, ModelFunction function, UUID credentialId, UUID owner) {
    var use = PersonalKeyUse.of(attribution.domain(), function);
    UUID course = attribution.courseCohortId();
    if (use.isEmpty() || course == null || credentialId == null || owner == null) {
      return false;
    }
    var activation = use.get() == PersonalKeyUse.GENERATOR
        ? activations.generator(course, attribution.userId()) : activations.tutor(course);
    return activation.filter(a -> owner.equals(a.owner()) && credentialId.equals(a.model().credentialId()))
        .isPresent();
  }

  // Tope por alumno: lo que gastó con el tutor de la key personal no puede
  // superar su asignación del curso. Sin asignación no hay tope.
  private boolean capReached(UUID course, UUID student) {
    return student != null && activations.studentAllocation(course, student)
        .map(allocated -> activations.personalTutorSpend(course, student).compareTo(allocated) >= 0)
        .orElse(false);
  }

  private static ModelCandidate candidate(Activation activation) {
    return new ModelCandidate(0, activation.model().deployment(), activation.model().credentialId());
  }
}
