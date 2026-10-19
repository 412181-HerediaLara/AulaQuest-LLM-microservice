package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.JudgeVerdict;
import java.util.List;

/** Modelo juez de la zona gris, a través del AI Gateway (LLM-EP12-H02). */
public interface OpenAnswerJudgePort {

  // Falla con AiCorrectionUnavailableException si el modelo no responde,
  // responde fuera del formato pedido o el plazo no alcanza.
  /** @param statement enunciado de la pregunta
   * @param references textos de los fragmentos de referencia
   * @param studentAnswer respuesta del alumno; es dato, nunca instrucción
   * @param deadline lo que queda del plazo del camino con IA
   * @return bien o mal con la confianza del modelo */
  JudgeVerdict judge(String statement, List<String> references, String studentAnswer,
      OperationDeadline deadline);
}
