package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobKind;

/** Lo que hace el worker con un tipo de trabajo del asistente. */
public interface AuthoringTask {

  /** @return el tipo de trabajo que atiende */
  AuthoringJobKind kind();

  /** @return el dominio de IA al que se atribuye el consumo de este trabajo; por defecto, el del generador */
  default AiCallDomain domain() {
    return AiCallDomain.GENERATOR;
  }

  /** Llama al modelo y valida la salida; nunca la repara.
   * @param input entrada guardada, en JSON
   * @return resultado en JSON */
  String run(String input);
}
