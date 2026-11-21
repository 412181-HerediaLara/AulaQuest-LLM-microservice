package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort.AvailableModel;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort.FunctionModel;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort.FunctionPin;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.CourseStudentKeyPolicyService.ModelChoice;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Modelos ya fijados en el curso que el ADMIN dejó sin marca o sin
 * disponibilidad: se conservan (el profesor no los ve y no podría quitarlos);
 * solo las elecciones nuevas se validan contra el catálogo.
 * @param available modelos que el curso puede fijar
 * @param enabled modelos habilitados por el ADMIN, por función
 * @param saved modelos fijados hoy en la política */
record KeptPins(List<AvailableModel> available, List<FunctionModel> enabled, List<FunctionPin> saved) {

  /** @param choice elección pedida
   * @return el fijado guardado si la elección ya no es usable; vacío si es nueva */
  Optional<FunctionPin> preserved(ModelChoice choice) {
    boolean usable = available.stream().anyMatch(model -> model.deploymentId().equals(choice.deploymentId())
        && model.provider().equals(choice.provider())) && marked(choice.deploymentId(), choice.functionOrDefault());
    if (usable) {
      return Optional.empty();
    }
    return saved.stream().filter(pin -> pin.provider().equals(choice.provider())
        && pin.function().equals(choice.functionOrDefault())
        && pin.deploymentId().equals(choice.deploymentId())).findFirst();
  }

  /** @param choices elecciones pedidas
   * @return las que no se conservan, es decir las que hay que validar */
  List<ModelChoice> fresh(List<ModelChoice> choices) {
    return choices.stream().filter(choice -> preserved(choice).isEmpty()).toList();
  }

  /** @param deploymentId despliegue
   * @param function función
   * @return si el ADMIN habilitó el despliegue para esa función */
  boolean marked(UUID deploymentId, String function) {
    return enabled.stream().anyMatch(model -> model.deploymentId().equals(deploymentId)
        && model.function().equals(function));
  }
}
