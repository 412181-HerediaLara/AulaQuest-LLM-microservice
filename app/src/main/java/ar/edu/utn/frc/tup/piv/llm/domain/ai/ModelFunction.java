package ar.edu.utn.frc.tup.piv.llm.domain.ai;

/** Las funciones de IA del producto
 * ([04](../../../../../../../../../../../../docs/04-funciones-de-ia.md)). Solo
 * {@link #TUTOR} tiene un adaptador cableado hoy (LLM-S01-H10); el resto queda
 * declarado para que la tabla función→proveedor+modelo (function_model_config)
 * no tenga que migrarse de nuevo cuando se sumen. {@link #EMBEDDING} se agrega
 * para EP-09 (RAG) — no es una función de generación de texto sino. */
public enum ModelFunction {
  /** Tutor conversacional (H10) — único con adaptador cableado hoy. */
  TUTOR,
  /** Evaluación automática de intentos contra rúbrica. */
  EVALUATOR,
  /** Moderación de contenido en interacciones. */
  MODERATOR,
  /** Generación de material (p.ej. propuestas de golden set). */
  GENERATOR,
  /** Vectorización de texto para RAG (EP-09), resuelta por {@link
   * EmbeddingPort} en vez de un puerto de texto. */
  EMBEDDING
}
