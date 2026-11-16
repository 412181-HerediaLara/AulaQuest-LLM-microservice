package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation;

/** Avisa que una inferencia llegó a un estado terminal, para que el llamador
 * no tenga que consultarla por HTTP. Es un aviso: el resultado se sigue
 * leyendo con el GET, que es la fuente de verdad. */
public interface InferenceStatusAnnouncer {

  /** @param terminal operación ya guardada en su estado terminal
   * @param externalReference referencia opaca del llamador, o {@code null} */
  void announce(InferenceOperation terminal, String externalReference);
}
