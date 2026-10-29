package ar.edu.utn.frc.tup.piv.llm.messaging.kafka;

import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** DAO del outbox transaccional (patrón outbox, {@code
 * .skill-hub/kafka-event-contract-rules.md}). Sigue el estilo JdbcTemplate ya
 * usado por {@code AuditRepository}/{@code IdempotencyRepository}. */
@Repository
public class EventOutboxRepository {

  /** Máximo de reintentos por fila; las superadas se omiten del poll. */
  public static final int MAX_PUBLISH_ATTEMPTS = 10;

  /** Tipo de evento que la purga conserva: es la única marca de que un intento
   * ya cerró sin nota, y el contrato promete publicarlo una sola vez. Debe ser
   * igual al que publica el evaluador: lo fija {@code EventOutboxRetentionIT}. */
  public static final String RETAINED_EVENT_TYPE = "SCORE_NOT_EVALUATED";

  /** Resultado exitoso de la ingesta por referencia (contrato con Tema 02). */
  public static final String MATERIAL_INDEXED = "MATERIAL_INDEXED";
  /** Fallo terminal de la ingesta por referencia (contrato con Tema 02). */
  public static final String MATERIAL_INDEXING_FAILED = "MATERIAL_INDEXING_FAILED";

  /** Organización de un curso para las filas del outbox: el dueño registrado en
   * {@code llm.course_organizations}, o NULL si el curso nunca se registró (la
   * restricción de {@code llm.event_outbox} rechaza la fila). Recibe el id del
   * curso como único parámetro y no debe usarse con un curso nulo (evento de
   * plataforma). */
  public static final String ORGANIZATION_OF_COURSE_SQL =
      // El id pasa a uuid en una subconsulta no correlacionada (un id que no es
      // UUID da null): así la búsqueda usa la PK y no recorre la tabla.
      "(select o.organization_id from llm.course_organizations o"
          + " where o.course_id = (select case when c.id ~* '"
          + "^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'"
          + " then c.id::uuid end from (select ?::text as id) c))";

  /** Acceso JDBC a la tabla `llm.event_outbox`. */
  private final JdbcTemplate jdbc;
  /** Serializa el payload del evento a JSON con los nombres del cable en snake_case. */
  private final ObjectMapper mapper;
  /** Modo multi-organización; sin él, un curso sin dueño siempre es un error. */
  private final OrganizationScopeContext organizationScope;

  /** @param jdbcParam acceso JDBC a usar
   * @param mapperParam serializador JSON a usar */
  public EventOutboxRepository(JdbcTemplate jdbcParam, ObjectMapper mapperParam) {
    this(jdbcParam, mapperParam, null);
  }

  /** @param jdbcParam acceso JDBC a usar
   * @param mapperParam serializador JSON a usar
   * @param organizationScopeParam modo multi-organización vigente */
  @Autowired
  public EventOutboxRepository(
      JdbcTemplate jdbcParam, ObjectMapper mapperParam,
      OrganizationScopeContext organizationScopeParam) {
    this.jdbc = jdbcParam;
    this.mapper = snakeCasePayloadMapper(mapperParam);
    this.organizationScope = organizationScopeParam;
  }

  /** El cable va en snake_case y el interior en camelCase: el nombre se decide
   * acá, en la frontera. Solo renombra propiedades de objetos; las claves de
   * mapas (las dimensiones) y los valores no cambian.
   * @param base serializador de la aplicación, que no se modifica
   * @return una copia que escribe los nombres de propiedad en snake_case */
  public static ObjectMapper snakeCasePayloadMapper(ObjectMapper base) {
    return base.copy().setPropertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE);
  }

  /** @param envelope envelope del evento a persistir
   * @param topic tópico Kafka de destino
   * @param messageKey clave de partición del mensaje
   * @param requestId identificador de correlación de la request
   * @param traceparent traza W3C de la request que originó el evento
   * @return {@code true} si insertó; llamar dentro de la transacción del llamador */
  public boolean insert(
      EventEnvelope envelope,
      String topic,
      String messageKey,
      String requestId,
      String traceparent) {
    return jdbc.update(
        // Idempotencia de resultados de material (#7611): SOLO el duplicado
        // por el índice único parcial `event_outbox_unique_material_result`
        // se ignora. Un choque de la PK (event_id) ya no se traga: un
        // event_id repetido es un bug, no un duplicado legítimo.
        "insert into llm.event_outbox (event_id, topic, message_key, event_type, producer,"
            + " occurred_at, payload, request_id, traceparent, organization_id) values (?, ?, ?, ?,"
            + " ?, ?, ?::jsonb, ?, ?, ?) on conflict (event_type, message_key, (payload ->> 'version'))"
            + " where event_type in ('MATERIAL_INDEXED', 'MATERIAL_INDEXING_FAILED') do nothing",
        envelope.eventId(),
        topic,
        messageKey,
        envelope.eventType(),
        envelope.producer(),
        Timestamp.from(envelope.timestamp().toInstant()),
        toJson(envelope.payload()),
        requestId,
        traceparent,
        envelope.organizationId()) > 0;
  }

  /** Stores a course event that cannot be safely published without its tenant.
   * @param topic event's intended source topic
   * @param messageKey partition key
   * @param envelope original event envelope, retained for investigation/replay
   */
  public void deadLetterMissingOrganization(
      String topic, String messageKey, EventEnvelope envelope) {
    deadLetterMissingOrganization(topic, messageKey, missingOrganizationEnvelopeJson(envelope));
  }

  /** @param topic event's intended source topic
   * @param messageKey partition key
   * @param rawValue serialized event rejected for missing tenant context
   */
  public void deadLetterMissingOrganization(String topic, String messageKey, String rawValue) {
    jdbc.update(
        "insert into llm.event_dead_letter (source_topic, message_key, raw_value, reason)"
            + " values (?, ?, ?, ?)",
        topic,
        messageKey,
        rawValue,
        "MISSING_ORGANIZATION_ID");
  }

  private String missingOrganizationEnvelopeJson(EventEnvelope envelope) {
    try {
      var node = mapper.createObjectNode();
      node.put("event_id", envelope.eventId().toString());
      node.put("event_type", envelope.eventType());
      node.put("event_version", EventEnvelope.CURRENT_VERSION);
      node.put("timestamp", envelope.timestamp().toInstant().toString());
      node.put("producer", envelope.producer());
      node.set("payload", mapper.valueToTree(envelope.payload()));
      return mapper.writeValueAsString(node);
    } catch (Exception exception) {
      throw new IllegalStateException("No se pudo serializar el evento para dead-letter", exception);
    }
  }

  /** Resolves the owning organization of a course without inventing a fallback.
   * @param courseId course identifier
   * @return registered organization, if any
   */
  public Optional<UUID> findOrganizationOfCourse(Object courseId) {
    if (courseId == null) {
      return Optional.empty();
    }
    return Optional.ofNullable(jdbc.queryForObject(
        "select " + ORGANIZATION_OF_COURSE_SQL, UUID.class, courseId.toString()));
  }

  /** @param courseId curso del agregado que reporta el evento, o {@code null}
   *     si el evento es de plataforma
   * @return la organización dueña del curso, o {@code null} para un evento de
   *     plataforma o de un curso sin dueño registrado con multi-org apagado
   * @throws IllegalStateException si el curso nunca se registró y multi-org
   *     está encendido: no hay organización por defecto */
  public UUID organizationOfCourse(Object courseId) {
    if (courseId == null) {
      return null;
    }
    UUID organizationId = jdbc.queryForObject(
        "select " + ORGANIZATION_OF_COURSE_SQL, UUID.class, courseId.toString());
    if (organizationId == null
        && (organizationScope == null || organizationScope.isMultiOrgEnabled())) {
      throw new IllegalStateException("Course has no owning organization");
    }
    return organizationId;
  }

  /** @param limit cantidad máxima de filas a devolver
   * @return filas con menos de {@link #MAX_PUBLISH_ATTEMPTS} intentos */
  public List<OutboxRow> findUnpublished(int limit) {
    return jdbc.query(
        "select event_id, topic, message_key, event_type, producer, occurred_at, payload, "
            + "request_id, traceparent, attempts, organization_id "
            + "from llm.event_outbox where published_at is null and attempts < ? "
            + "order by created_at asc limit ?",
        (rs, rowNum) ->
            new OutboxRow(
                new EventIdentity(
                    (UUID) rs.getObject("event_id"),
                    rs.getString("topic"),
                    rs.getString("message_key")),
                new EventMetadata(
                    rs.getString("event_type"),
                    rs.getString("producer"),
                    rs.getTimestamp("occurred_at").toInstant().atOffset(java.time.ZoneOffset.UTC),
                    rs.getObject("organization_id", UUID.class)),
                new Delivery(
                    rs.getString("payload"),
                    new OutboxRow.Correlation(
                        rs.getString("request_id"), rs.getString("traceparent")),
                    rs.getInt("attempts"))),
        MAX_PUBLISH_ATTEMPTS, limit);
  }

  /** @param eventId evento a marcar como publicado */
  public void markPublished(UUID eventId) {
    jdbc.update("update llm.event_outbox set published_at = now() where event_id = ?", eventId);
  }

  /** Finalizes a rejected event after it has been durably written to dead-letter.
   * @param eventId event moved to dead-letter
   */
  public void markDeadLettered(UUID eventId) {
    jdbc.update(
        "update llm.event_outbox set published_at = now(), attempts = ? where event_id = ?",
        MAX_PUBLISH_ATTEMPTS,
        eventId);
  }

  /** @param eventId evento cuyo envío a Kafka falló; el contador queda acotado
   * a {@link #MAX_PUBLISH_ATTEMPTS} - 1 para que la fila nunca salga del poll
   * por una caída de infraestructura. */
  public void recordAttemptFailure(UUID eventId) {
    jdbc.update(
        "update llm.event_outbox set attempts = least(attempts + 1, ?) where event_id = ?",
        MAX_PUBLISH_ATTEMPTS - 1,
        eventId);
  }

  /** Descarta la fila del poll marcándola con el tope de intentos. Usar solo
   * cuando el payload es JSON inválido.
   * @param eventId evento con payload corrupto */
  public void markCorrupt(UUID eventId) {
    jdbc.update(
        "update llm.event_outbox set attempts = ? where event_id = ?",
        MAX_PUBLISH_ATTEMPTS,
        eventId);
  }

  /** Elimina filas publicadas más antiguas que el período de retención, salvo
   * las de {@link #RETAINED_EVENT_TYPE}: sin ellas un cierre reenviado con otro
   * eventId volvería a publicar el resultado sin nota.
   * @param retentionDays días que se conservan las filas publicadas
   * @return cantidad de filas eliminadas */
  public int purgePublished(int retentionDays) {
    return jdbc.update(
        "delete from llm.event_outbox"
            + " where published_at is not null"
            + " and published_at < now() - (? * interval '1 day')"
            + " and event_type <> ?",
        retentionDays,
        RETAINED_EVENT_TYPE);
  }

  /** Dice si ya se encoló un evento de ese tipo para esa clave. Mira también
   * las filas ya publicadas, hasta que las purga la retención (que conserva
   * las de {@link #RETAINED_EVENT_TYPE}).
   * @param eventType tipo del evento buscado
   * @param messageKey clave de partición del mensaje
   * @return {@code true} si hay al menos una fila */
  public boolean exists(String eventType, String messageKey) {
    Boolean found =
        jdbc.queryForObject(
            "select exists (select 1 from llm.event_outbox"
                + " where event_type = ? and message_key = ?)",
            Boolean.class,
            eventType,
            messageKey);
    return Boolean.TRUE.equals(found);
  }

  /** Cuenta las filas sin publicar que ya no entran al poll: payload corrupto o
   * con {@link #MAX_PUBLISH_ATTEMPTS} fallos acumulados antes de que el contador
   * tuviera tope. Nunca se purgan solas, por eso se reportan.
   * @return cantidad de filas sin publicar con el tope de intentos alcanzado */
  public int countStuck() {
    Integer stuck =
        jdbc.queryForObject(
            "select count(*) from llm.event_outbox where published_at is null and attempts >= ?",
            Integer.class,
            MAX_PUBLISH_ATTEMPTS);
    return stuck == null ? 0 : stuck;
  }

  /**
   * Cuenta resultados de material persistidos pero pendientes de Kafka.
   *
   * @param olderThan instante que separa el retraso operativo del reciente
   * @return cantidad de resultados aún pendientes de publicación
   */
  public long countUnpublishedMaterialResults(OffsetDateTime olderThan) {
    Long pending = jdbc.queryForObject(
        "select count(*) from llm.event_outbox where published_at is null and created_at < ?"
            + " and event_type in (?, ?)",
        Long.class,
        Timestamp.from(olderThan.toInstant()),
        MATERIAL_INDEXED,
        MATERIAL_INDEXING_FAILED);
    return pending == null ? 0L : pending;
  }

  private String toJson(Object payload) {
    try {
      return mapper.writeValueAsString(payload);
    } catch (Exception exception) {
      throw new IllegalStateException("No se pudo serializar el payload del evento", exception);
    }
  }

  /** Identidad del evento pendiente.
   * @param eventId identificador del evento
   * @param topic tópico Kafka destino
   * @param messageKey clave de partición */
  public record EventIdentity(UUID eventId, String topic, String messageKey) { }

  /** Metadatos de publicación del evento.
   * @param eventType tipo de evento
   * @param producer productor del evento
   * @param occurredAt instante de ocurrencia
   * @param organizationId organización dueña; {@code null} si es de plataforma */
  public record EventMetadata(
      String eventType, String producer, OffsetDateTime occurredAt, UUID organizationId) {
    /** Evento de plataforma, sin organización.
     * @param typeParam tipo de evento
     * @param producerParam productor del evento
     * @param occurredParam instante de ocurrencia */
    public EventMetadata(String typeParam, String producerParam, OffsetDateTime occurredParam) {
      this(typeParam, producerParam, occurredParam, null);
    }
  }

  /** Datos de entrega y reintentos.
   * @param payloadJson carga serializada
   * @param correlation contexto de correlación
   * @param attempts cantidad de intentos */
  public record Delivery(String payloadJson, OutboxRow.Correlation correlation, int attempts) { }

  /** Fila pendiente de publicación en el outbox.
   * @param identity identidad del evento
   * @param metadata metadatos de publicación
   * @param delivery datos de entrega */
  public record OutboxRow(EventIdentity identity, EventMetadata metadata, Delivery delivery) {
    /** @return identificador del evento */
    public UUID eventId() {
      return identity.eventId();
    }
    /** @return tópico Kafka destino */
    public String topic() {
      return identity.topic();
    }
    /** @return clave de partición */
    public String messageKey() {
      return identity.messageKey();
    }
    /** @return tipo de evento */
    public String eventType() {
      return metadata.eventType();
    }
    /** @return productor del evento */
    public String producer() {
      return metadata.producer();
    }
    /** @return instante de ocurrencia */
    public OffsetDateTime occurredAt() {
      return metadata.occurredAt();
    }
    /** @return organización dueña del evento, o {@code null} si es de plataforma */
    public UUID organizationId() {
      return metadata.organizationId();
    }
    /** @return carga serializada */
    public String payloadJson() {
      return delivery.payloadJson();
    }
    /** @return contexto de correlación */
    public Correlation correlation() {
      return delivery.correlation();
    }
    /** @return cantidad de intentos */
    public int attempts() {
      return delivery.attempts();
    }

    /** @param requestId identificador de correlación de la request
     * @param traceparent traza W3C de la request que originó el evento */
    public record Correlation(String requestId, String traceparent) { }
  }
}
