package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService;
import java.util.Objects;

/** La key del alumno con la que responde el cuaderno y el modelo del curso.
 * @param call credencial del alumno y despliegue que fija el modelo
 * @param provider proveedor de la key, para avisar si falla */
public record StudentKeyUse(ModelInvocationService.StudentCall call, String provider) {
  /** Exige la llamada y el proveedor. */
  public StudentKeyUse {
    Objects.requireNonNull(call, "call");
    Objects.requireNonNull(provider, "provider");
  }
}
