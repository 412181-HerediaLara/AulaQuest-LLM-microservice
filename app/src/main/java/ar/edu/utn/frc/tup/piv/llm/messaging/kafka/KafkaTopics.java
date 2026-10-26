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

  /** Tópico del dominio Comunidad (Tema 14): de ahí entran las menciones al
   * agente en los foros ({@code COMMUNITY_AGENT_MENTIONED}). Key: request_id. */
  public static final String COMMUNITY_EVENTS = "community.events";

  /** Tópico de Backoffice: de ahí entran los valores de los parámetros que declaramos
   * ({@code PARAMETER_DEFINITION_CREATED}, {@code GLOBAL_CONFIGURATION_CHANGED}). */
  public static final String ADMINISTRATION_EVENTS = "administration.events";

  /** Tópico de eventos de evaluación usado por listeners y workers de resiliencia F5. */
  public static final String EVALUATION_EVENTS = "evaluation-events";

  /** Evento publicado al agotarse reintentos de evaluación diferida
   * (D-117, D-119). */
  public static final String SCORE_DEFERRED_RETRY_EXHAUSTED = "SCORE_DEFERRED_RETRY_EXHAUSTED";

  /** Evento publicado ante indisponibilidad del evaluador activo (D-110, D-111). */
  public static final String EVALUATOR_UNAVAILABLE = "EVALUATOR_UNAVAILABLE";

  /** Evento publicado ante recuperación operativa del evaluador (D-112). */
  public static final String EVALUATOR_RECOVERED = "EVALUATOR_RECOVERED";

  private KafkaTopics() { }
}
