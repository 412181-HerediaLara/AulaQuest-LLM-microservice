package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.util.List;
import java.util.UUID;

/** Puerto de búsqueda léxica (LLM-EP09-H10, T2): recupera fragmentos por
 * coincidencia de términos sobre el índice determinístico, con el score ya
 * normalizado a {@code [0,1]} ({@link LexicalScoreNormalizer}). Es la puerta del
 * modo SIN IA; su consumo por la consulta es LLM-EP09-H11. */
public interface LexicalSearchPort {

  /** @param courseCohortId cohorte propietaria (aislamiento obligatorio)
   * @param documentIds documentos autorizados sobre los que buscar
   * @param query texto de la consulta
   * @param topK cantidad máxima de fragmentos a devolver
   * @return los fragmentos más relevantes, con su score normalizado */
  List<DocumentChunk> searchTopK(
      UUID courseCohortId, List<UUID> documentIds, String query, int topK);

  /** Como {@link #searchTopK}, pero basta un término ({@link AnyTermQuery}).
   * @param courseCohortId cohorte propietaria (aislamiento obligatorio)
   * @param documentIds documentos autorizados sobre los que buscar
   * @param query texto de la consulta
   * @param topK cantidad máxima de fragmentos a devolver
   * @return los fragmentos más relevantes, con su score normalizado */
  default List<DocumentChunk> searchAnyTermTopK(
      UUID courseCohortId, List<UUID> documentIds, String query, int topK) {
    // searchTopK exige todos los términos y la usa el tutor. Delegar por defecto
    // deja al puerto como interfaz funcional para los respaldos sin índice.
    return searchTopK(courseCohortId, documentIds, query, topK);
  }

  /** Primeros fragmentos de un documento, para {@link RepeatedLines}.
   * @param courseCohortId cohorte propietaria (aislamiento obligatorio)
   * @param documentId documento
   * @param limit cantidad máxima de fragmentos
   * @return los textos, en el orden del documento */
  default List<String> chunkTexts(UUID courseCohortId, UUID documentId, int limit) {
    // Por defecto ninguno: sin índice no se limpia nada.
    return List.of();
  }
}
