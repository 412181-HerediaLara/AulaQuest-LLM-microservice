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
  EMBEDDING,
  /** Moderación social del chat (EP-08), en vivo.
   * Sin asignación de modelo (el ruteo es el Round Robin de moderación) y con
   * presupuesto propio, aparte del clasificador de intención del tutor
   * ({@link #MODERATOR}). */
  SOCIAL_MODERATION,
  /** Re-moderación en cola de los mensajes que quedaron PENDING: presupuesto
   * propio, para que agotar el del chat no impida rescatarlos. */
  SOCIAL_MODERATION_QUEUE,
  /** Moderación social en lote (calibración, vista previa y grabación del
   * corpus): presupuesto aparte para que un lote no agote el del chat. */
  SOCIAL_MODERATION_BATCH,
  /** Presupuesto del corrector de preguntas abiertas (LLM-EP12-H02 · T5 y
   * #240): sus embeddings y su juez. El juez usa el modelo de
   * {@link #EVALUATOR} y los embeddings el de {@link #EMBEDDING}; agotarlo
   * deja al corrector sin IA y no al evaluador ni al RAG, ni al revés. */
  OPEN_ANSWER_GRADER,
  /** Evaluador de desafíos prácticos: modelo propio, asignable global y por
   * curso, aparte del evaluador del tutor ({@link #EVALUATOR}). Sin
   * calibración en este servicio: las rúbricas las maneja Desafíos. */
  PRACTICAL_GRADER;

  /** La moderación social no tiene modelo asignable: la rutea su propio
   * Round Robin y no figura en el CHECK de function_model_config. El
   * corrector tampoco: toma los modelos de {@link #EVALUATOR} y
   * {@link #EMBEDDING}.
   * @return true si la función admite un modelo asignado */
  public boolean assignable() {
    return this != SOCIAL_MODERATION && this != SOCIAL_MODERATION_QUEUE
        && this != SOCIAL_MODERATION_BATCH && this != OPEN_ANSWER_GRADER;
  }
}
