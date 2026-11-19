package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.List;
import java.util.UUID;

/** Lectura del equipo de evaluación y calibración de la organización de la
 * llamada: el modelo asignado a cada función, con su credencial y sus límites. */
public interface EvaluationTeamReadPort {
  /** @param functions funciones del equipo a leer
   * @return las que tienen modelo asignado en la organización; las demás no
   *     aparecen */
  List<Member> read(List<ModelFunction> functions);

  // Modelo asignado a una función, con su credencial y límites.
  record Member(ModelFunction function, UUID deploymentId, UUID credentialId, String credentialName,
                String providerKey, String modelId, String contextWindowTokens, String limitsSource) { }
}
