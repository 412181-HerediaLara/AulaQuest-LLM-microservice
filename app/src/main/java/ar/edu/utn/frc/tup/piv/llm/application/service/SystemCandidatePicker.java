package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService.SystemPick;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.TutorRoutingDependencies;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.Optional;

/** Elige el primer candidato elegible de la cadena de una función para
 * fijarlo en un turno del asistente. No llama a ningún modelo. */
final class SystemCandidatePicker {
  /** Dependencias del recorrido TUTOR, ausentes sin cadena configurada. */
  private final Optional<TutorRoutingDependencies> tutorRouting;
  /** Key de cada llamada, de donde sale la credencial de un candidato. */
  private final CourseKeyRouting keys;

  /** @param routingParam dependencias del recorrido TUTOR
   * @param keysParam key de cada llamada */
  SystemCandidatePicker(Optional<TutorRoutingDependencies> routingParam, CourseKeyRouting keysParam) {
    this.tutorRouting = routingParam;
    this.keys = keysParam;
  }

  /** @param function TUTOR or CODE_AGENT
   * @return el candidato, o vacío si no hay cadena habilitada con un
   *     candidato elegible */
  Optional<SystemPick> pick(ModelFunction function) {
    if (!function.tutorProfile() || tutorRouting.isEmpty()) {
      return Optional.empty();
    }
    var routing = tutorRouting.get();
    var course = AiCallScope.current().courseCohortId();
    var courseChain = course == null ? null : routing.chains().loadRuntime(function, course);
    var chain = courseChain != null ? courseChain : routing.chains().loadRuntime(function);
    if (!chain.enabled()) {
      return Optional.empty();
    }
    // Un despliegue sin credencial del sistema (catálogo de Codex) nunca
    // es candidato del sistema: solo se invoca con la key del alumno.
    return chain.candidates().stream().filter(routing.eligibility()::isEligible)
        .map(candidate -> new SystemPick(candidate.credentialId() != null ? candidate.credentialId()
            : keys.credentialOf(candidate.deployment()), candidate.deployment().id(),
            candidate.deployment().provider(), candidate.deployment().modelId()))
        .filter(pick -> pick.credentialId() != null).findFirst();
  }
}
