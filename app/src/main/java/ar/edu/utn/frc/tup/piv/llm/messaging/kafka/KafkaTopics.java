package ar.edu.utn.frc.tup.piv.llm.messaging.kafka;

/** Topics Kafka que usa {@code llm-service}, tal como figuran en {@code
 * docs/contracts/llm-service.asyncapi.yaml}. Sigue la regla de {@code
 * .skill-hub/contratos-kafka.md} §1: un dominio, un tópico {@code
 * <dominio>.events}, y el hecho se distingue por {@code eventType}. Los
 * tópicos los crea Notificaciones (G02); los grupos no pueden crearlos. */
public final class KafkaTopics {

  /** Tópico del dominio Evaluación LLM: lo emitido por llm-service
   * (`SCORE_*`, `MESSAGE_UNBLOCKED`, `COURSE_MATERIAL_INGESTION_FAILED`) y lo
   * dirigido a él (`ATTEMPT_CLOSED`). */
  public static final String LLM_EVENTS = "llm.events";

  /** Tópico del dominio Cursos (Tema 02): de ahí entran los eventos de material
   * (`COURSE_MATERIAL_UPLOADED`/`_UPDATED`/`_REMOVED`). Message Key: courseCohortId. */
  public static final String COURSES_EVENTS = "courses.events";

  private KafkaTopics() { }
}
