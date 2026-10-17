package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Deja en dead-letter (CA4 de LLM-EP01-H07) los eventos sin {@code eventId} o
 * mal formados, para que el consumo de la partición siga sin bloquearse. Los
 * grupos no pueden crear tópicos (KAFKA_EVENT_STANDARD.md §4), así que el
 * dead-letter no es un tópico {@code <topic>.dlt}: es la tabla {@code
 * event_dead_letter}, de solo escritura, que se inspecciona con SQL. <p>Se
 * llama dentro de la transacción del consumidor: el registro se confirma. */
@Component
public class DeadLetterPublisher {

  /** Logger de esta clase. */
  private static final Logger LOG = LoggerFactory.getLogger(DeadLetterPublisher.class);

  /** Acceso JDBC a la tabla `llm.event_dead_letter`. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam acceso JDBC a usar */
  public DeadLetterPublisher(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** Registra un evento no procesable en dead-letter, sin bloquear el consumo
   * de la partición. No hay puntos de extensión pensados para subclases.
   * @param sourceTopic tópico del que vino el evento
   * @param key clave del mensaje Kafka, si viene informada
   * @param rawValue cuerpo crudo del mensaje
   * @param reason motivo por el que el evento no se pudo procesar */
  public void send(String sourceTopic, String key, String rawValue, String reason) {
    LOG.warn("Evento enviado a dead-letter [topic={}, reason={}]", sourceTopic, reason);
    jdbc.update(
        "insert into llm.event_dead_letter (source_topic, message_key, raw_value, reason) values"
            + " (?, ?, ?, ?)",
        sourceTopic,
        key,
        rawValue,
        reason);
  }

  /** Como {@link #send}, sin guardar el contenido del aviso (US #4993): en
   * {@code payload} van solo sus metadatos ({@link RedactedEvent}).
   * @param sourceTopic tópico del que vino el aviso
   * @param key clave del mensaje Kafka, si viene informada
   * @param rawValue cuerpo crudo del aviso; no se persiste
   * @param reason motivo propio, nunca el mensaje de una excepción de lectura */
  public void sendRedacted(String sourceTopic, String key, String rawValue, String reason) {
    LOG.warn("Evento enviado a dead-letter [topic={}, reason={}]", sourceTopic, reason);
    jdbc.update(
        "insert into llm.event_dead_letter (source_topic, message_key, payload, reason) values"
            + " (?, ?, ?::jsonb, ?)",
        sourceTopic,
        RedactedEvent.safeKey(key),
        RedactedEvent.metadata(rawValue),
        reason);
  }

  /** Registra el evento conservando el cuerpo crudo para que sea replayable;
   * delega en {@link #send(String, String, String, String)}.
   * @param sourceTopic tópico del que vino el evento
   * @param key clave del mensaje Kafka, si viene informada
   * @param reason motivo por el que no se pudo procesar
   * @param rawValue cuerpo crudo del mensaje consumido */
  public void deadLetter(String sourceTopic, String key, String reason, String rawValue) {
    send(sourceTopic, key, rawValue, reason);
  }

  /** Variante de compatibilidad sin cuerpo crudo; delega con {@code null} en
   * {@link #deadLetter(String, String, String, String)}.
   * @param sourceTopic tópico del que vino el evento
   * @param key clave del mensaje Kafka, si viene informada
   * @param reason motivo por el que no se pudo procesar */
  public void deadLetter(String sourceTopic, String key, String reason) {
    deadLetter(sourceTopic, key, reason, null);
  }
}
