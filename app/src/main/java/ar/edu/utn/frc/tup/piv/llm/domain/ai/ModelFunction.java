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
  /** Practical challenge authoring copilot: proposes a reviewable file
   * ChangeSet. It is a different function from {@link #GENERATOR} even though
   * both produce material. */
  AUTHORING,
  /** Vectorización de texto para RAG (EP-09), resuelta por {@link
   * EmbeddingPort} en vez de un puerto de texto. */
  EMBEDDING,
  /** Moderación social del chat (EP-08), en vivo, con presupuesto propio,
   * aparte del clasificador de intención del tutor ({@link #MODERATOR}). Su
   * asignación global (principal que decide y un respaldo) arma el Round Robin
   * de moderación; sin asignación rige {@code llm.moderation.classifiers}. */
  SOCIAL_MODERATION,
  /** Re-moderación en cola de los mensajes que quedaron PENDING: presupuesto
   * propio, para que agotar el del chat no impida rescatarlos. */
  SOCIAL_MODERATION_QUEUE,
  /** Moderación social en lote (calibración, vista previa y grabación del
   * corpus): presupuesto aparte para que un lote no agote el del chat. */
  SOCIAL_MODERATION_BATCH,
  /** Corrector de preguntas abiertas (LLM-EP12-H02): presupuesto propio (T5 y
   * #240) y, desde el registro del 2026-10-23 (D6), modelo propio, asignable
   * global y por curso, aparte del evaluador del tutor. Sin asignación usa el
   * modelo de {@link #EVALUATOR}; sus embeddings, el de {@link #EMBEDDING}.
   * Agotar su presupuesto deja al corrector sin IA y no al evaluador ni al RAG,
   * ni al revés. */
  OPEN_ANSWER_GRADER,
  /** Evaluador de desafíos prácticos: modelo propio, asignable global y por
   * curso, aparte del evaluador del tutor ({@link #EVALUATOR}). Sin
   * calibración en este servicio: las rúbricas las maneja Desafíos. */
  PRACTICAL_GRADER,
  /** Agente del curso (`@agente` en chats y foros). Modelo y política propios,
   * asignables global y por curso. Sin modelo asignado queda apagado: nunca
   * usa los modelos de {@link #TUTOR} (desde V276). El dominio de consumo
   * sigue siendo {@code agent}. */
  AGENT,
  /** Agente de código: niveles ASSISTED y AGENT de /assistant/steps. Mismo perfil de
   * ejecución que el Tutor pero separado (cadena, failover, plazo, breaker, cupos y
   * presupuesto propios). Sin modelo asignado queda deshabilitado: nunca usa los
   * modelos del Tutor. */
  CODE_AGENT,
  /** Copiloto de calibración: conversa con el docente y propone cambios al
   * bundle de calibración del curso. Modelo propio, asignable global y por
   * curso, sin respaldos, sin perfil de ejecución del Tutor y sin BYOK. */
  CALIBRATION_COPILOT,
  /** Evaluador B del equipo de evaluación: corrige el mismo intento que
   * {@link #EVALUATOR} (el A), por separado y sin verlo, con la misma rúbrica y
   * las mismas skills, pero con un modelo de otra familia. Modelo propio,
   * asignable global y por curso, sin respaldos y con presupuesto propio. */
  EVALUATOR_B,
  /** Árbitro del equipo de evaluación: solo interviene en las dimensiones donde
   * A y B difieren de nivel, y solo puede decidir citando una regla o declarar
   * duda. Modelo propio, asignable global y por curso, sin respaldos y con
   * presupuesto propio. */
  EVALUATOR_ARBITER;

  /** La cola y los lotes de la moderación social no tienen modelo propio:
   * usan el de {@link #SOCIAL_MODERATION}.
   * @return true si la función admite un modelo asignado */
  public boolean assignable() {
    return this != SOCIAL_MODERATION_QUEUE && this != SOCIAL_MODERATION_BATCH;
  }

  /** La moderación social es de toda la plataforma: un curso no la reemplaza.
   * @return true si un curso puede asignarle su propio modelo */
  public boolean courseAssignable() {
    return assignable() && this != SOCIAL_MODERATION;
  }

  /** Solo el Tutor, el agente de código y la moderación social
   * admiten cadena de respaldos.
   * @return true si la función puede tener respaldos */
  public boolean supportsBackups() {
    return this == TUTOR || this == CODE_AGENT || this == SOCIAL_MODERATION;
  }

  /** @return cantidad máxima de respaldos; 0 si no admite */
  public int maxBackups() {
    return switch (this) {
      case TUTOR, CODE_AGENT -> 2;
      case SOCIAL_MODERATION -> 1;
      default -> 0;
    };
  }

  /** El evaluador de prácticos, el agente, el agente de código, el
   * clasificador de intención y el copiloto de calibración reaccionan solo a
   * sus propias llamadas: una ráfaga de otra función con el mismo proveedor no
   * les abre el breaker, y los timeouts del clasificador no dejan sin tutor al
   * alumno.
   * @return true si la función tiene un breaker aparte de las demás */
  public boolean ownBreaker() {
    return this == PRACTICAL_GRADER || this == AGENT || this == MODERATOR
        || this == CODE_AGENT || this == CALIBRATION_COPILOT || this == EVALUATOR_B
        || this == EVALUATOR_ARBITER;
  }

  /** @return true si la función responde con un objeto JSON: el evaluador
   * y los del equipo */
  public boolean jsonObjectResponse() {
    return this == EVALUATOR || evaluationTeam();
  }

  /** @return true si la función es parte del equipo de evaluación (B o árbitro) */
  public boolean evaluationTeam() {
    return this == EVALUATOR_B || this == EVALUATOR_ARBITER;
  }

  /** Solo los pasos del asistente de código declaran herramientas al modelo
   * (el Tutor, el agente y el resto no): un modelo que no devuelve llamadas
   * estructuradas no sirve para ella.
   * @return true si la función envía herramientas (tool calling) al modelo */
  public boolean usesTools() {
    return this == CODE_AGENT;
  }

  /** @return true si la función corre con el perfil de ejecución del Tutor */
  public boolean tutorProfile() {
    return this == TUTOR || this == CODE_AGENT;
  }
}
