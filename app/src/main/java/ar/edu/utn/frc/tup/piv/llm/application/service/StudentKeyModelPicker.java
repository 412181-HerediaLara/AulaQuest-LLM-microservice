package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort.FunctionPin;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Elige el modelo de un proveedor y función entre los que el curso fijó, en
 * orden de prioridad. La preferencia del alumno llega como identificador de
 * despliegue; hoy siempre es {@code null}. */
final class StudentKeyModelPicker {
  private StudentKeyModelPicker() { }

  /** @param pins modelos fijados por el curso, en orden
   * @param provider proveedor de la key
   * @param function {@code tutor} o {@code code_agent}
   * @param enabled despliegues que el ADMIN sigue habilitando para la función
   * @param preferredModelId despliegue que el alumno prefiere, o {@code null}
   * @return el primer modelo usable, o vacío si ninguno lo es */
  static Optional<FunctionPin> pickModel(List<FunctionPin> pins, String provider, String function,
      Set<UUID> enabled, UUID preferredModelId) {
    List<FunctionPin> candidates = pins.stream()
        .filter(pin -> provider.equals(pin.provider()) && function.equals(pin.function())).toList();
    if (preferredModelId != null) {
      Optional<FunctionPin> preferred = candidates.stream()
          .filter(pin -> preferredModelId.equals(pin.deploymentId()) && enabled.contains(pin.deploymentId()))
          .findFirst();
      if (preferred.isPresent()) {
        return preferred;
      }
    }
    return candidates.stream().filter(pin -> enabled.contains(pin.deploymentId())).findFirst();
  }
}
