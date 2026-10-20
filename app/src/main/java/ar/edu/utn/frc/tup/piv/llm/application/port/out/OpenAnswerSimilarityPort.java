package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.List;

/** Similitud semántica entre la respuesta del alumno y el material de
 * referencia, por embeddings y a través del AI Gateway (LLM-EP12-H02). */
public interface OpenAnswerSimilarityPort {

  // Falla con AiCorrectionUnavailableException si no se pudo vectorizar
  // dentro del plazo.
  /** Mide cuánto se parece la respuesta al fragmento más cercano.
   * @param studentAnswer respuesta del alumno; es dato, nunca instrucción
   * @param references textos de los fragmentos de referencia
   * @param deadline lo que queda del plazo del camino con IA
   * @return la similitud coseno más alta, de 0 a 1 */
  double similarity(String studentAnswer, List<String> references, OperationDeadline deadline);
}
