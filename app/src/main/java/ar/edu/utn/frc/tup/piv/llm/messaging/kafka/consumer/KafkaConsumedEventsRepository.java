package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** DAO de deduplicación del lado consumidor (CA2/CA3 de LLM-EP01-H07). Reservar
 * el {@code eventId} ANTES de aplicar el efecto: si ya existe, el insert falla
 * por PK y el llamador sabe que es un duplicado sin necesidad de reprocesar
 * nada. */
@Repository
public class KafkaConsumedEventsRepository {

  /** Acceso JDBC a la tabla `llm.kafka_consumed_events`. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam acceso JDBC a usar */
  public KafkaConsumedEventsRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** @param eventId identificador del evento a reservar
   * @param topic tópico del que vino el evento
   * @param eventType tipo/nombre del evento
   * @param consumerGroup grupo consumidor que procesa el evento
   * @return true si el eventId era nuevo y quedó reservado */
  public boolean tryReserve(UUID eventId, String topic, String eventType, String consumerGroup) {
    return jdbc.update(
          "insert into llm.kafka_consumed_events (event_id, topic, event_type, consumer_group)"
              + " values (?, ?, ?, ?) on conflict (event_id) do nothing",
          eventId,
          topic,
          eventType,
          consumerGroup) == 1;
  }

  /** Consulta sin reservar: el evento solo queda consumido junto con su efecto durable.
   * @param eventId identidad del envelope
   * @return si su procesamiento ya confirmó */
  public boolean wasConsumed(UUID eventId) {
    return Boolean.TRUE.equals(jdbc.queryForObject(
        "select exists(select 1 from llm.kafka_consumed_events where event_id = ?)", Boolean.class, eventId));
  }

  /** Serializa el cierre lógico, nunca la llamada al proveedor.
   * @param requestId clave estable del pedido del agente */
  public void lockAgentResolution(String requestId) {
    jdbc.queryForObject("select pg_advisory_xact_lock(hashtextextended(?, 0))", Object.class,
        "agent-resolution:" + requestId);
  }
}
