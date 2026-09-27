package ar.edu.utn.frc.tup.piv.llm.messaging.kafka;

/** Topics Kafka que usa {@code llm-service}, tal como figuran en {@code
 * docs/contracts/llm-service.asyncapi.yaml}. Los grupos no pueden crear
 * tópicos ({@code .skill-hub/contratos-kafka.md} §3): los asigna el grupo de
 * Notificaciones (G02) en {@code tpi-system-compose/event-bus/init-topics.sh}.
 * Un topic agrupa varios {@code eventType}; no crear un topic nuevo por cada
 * tipo de evento. */
public final class KafkaTopics {

  /** Publicado por llm-service: incidentes y resoluciones de moderación.
   * Existe en el broker compartido. */
  public static final String MODERATION_EVENTS = "system.moderation.events";

  /** Consumido desde practice-service (Tema 05). <b>Pedido a G02, todavía no
   * existe en el broker compartido.</b> */
  public static final String PRACTICE_EVENTS = "practice.events";

  /** Publicado por llm-service: score de los intentos evaluados
   * (`SCORE_CALCULATED`/`SCORE_DEFERRED`). <b>Pedido a G02, todavía no existe
   * en el broker compartido.</b> */
  public static final String EVALUATION_EVENTS = "evaluation.events";

  private KafkaTopics() { }
}
