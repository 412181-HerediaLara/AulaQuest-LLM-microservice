package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.List;
import java.util.UUID;

/** Busca en el RAG de la cohorte el material de una pregunta abierta a partir
 * de su enunciado (LLM-EP12, STATEMENT_SEARCH). Nunca recibe la respuesta del
 * alumno: el enunciado define qué evalúa la pregunta. */
public interface OpenAnswerMaterialSearchPort {

  // Solo documentos activos de la cohorte y sin fragmentos con instrucciones
  // embebidas. Vectorial solo si vectorAllowed; si no, o si la vectorial falla
  // o no encuentra nada, léxica, que no usa ningún modelo. Nunca lanza.
  /** @param courseCohortId cohorte de la ruta del pedido
   * @param statement enunciado de la pregunta
   * @param vectorAllowed si se puede vectorizar el enunciado
   * @return textos de los fragmentos, del más al menos relevante; vacía si no hay */
  List<String> searchByStatement(UUID courseCohortId, String statement, boolean vectorAllowed);
}
