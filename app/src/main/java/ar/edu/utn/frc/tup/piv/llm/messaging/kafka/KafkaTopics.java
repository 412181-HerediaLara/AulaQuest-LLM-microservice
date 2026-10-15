package ar.edu.utn.frc.tup.piv.llm.messaging.kafka;

/** Topics Kafka que usa {@code llm-service}, tal como figuran en {@code
 * docs/contracts/llm-service.asyncapi.yaml}. Sigue la regla de {@code
 * .skill-hub/contratos-kafka.md} §1: un dominio, un tópico {@code
 * <dominio>.events}, y el hecho se distingue por {@code eventType}. Los
 * tópicos los crea Notificaciones (G02); los grupos no pueden crearlos. */
public final class KafkaTopics {

  /** Tópico del dominio Evaluación LLM: lo emitido por llm-service (resultados
   * de evaluación y de ingesta de material) y lo dirigido a él
   * (`ATTEMPT_CLOSED`). */
  public static final String LLM_EVENTS = "llm.events";

  /** Tópico del dominio Cursos (Tema 02): de ahí entran los eventos de material
   * (`COURSE_MATERIAL_PUBLISHED`/`_RETIRED`). Message Key: courseCohortId. */
  public static final String COURSES_EVENTS = "courses.events";

  /** Tópico del dominio Chat (Tema 11): de ahí entra la reversión de un bloqueo
   * nuestro (`MODERATION_DECISION_REVERSED`). Message Key: message_id. */
  public static final String CHAT_EVENTS = "chat.events";

  private KafkaTopics() { }
}
