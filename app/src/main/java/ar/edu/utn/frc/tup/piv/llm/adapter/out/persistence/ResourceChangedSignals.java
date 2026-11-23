package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.EventOutboxRepository;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import java.sql.Savepoint;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

// Se escribe en llm.event_outbox dentro de la transacción del cambio, justo
// antes del commit: si se revierte, no queda señal. Una transacción deja una
// fila por (recurso, alcance) y no se agrega otra mientras haya una igual sin
// publicar: una ráfaga de llamadas a la IA se avisa una vez. Una fila que el
// relay ya tiene bloqueada para enviarla no cuenta: salió antes de este cambio
// y el front podría haber refrescado sin verlo. Es estático porque
// lo llaman los adaptadores JDBC que ya escriben esas tablas con su JdbcTemplate.
/** Señal {@code RESOURCE_CHANGED} hacia {@code llm.events} (issue #555): una
 * tabla de consumo o de créditos de IA cambió. No lleva datos de negocio;
 * notificaciones la reenvía por su SSE y el front vuelve a pedir la tabla. */
public final class ResourceChangedSignals {
  /** Tipo del evento en el sobre. */
  public static final String EVENT_TYPE = "RESOURCE_CHANGED";
  /** Admin &gt; Consumo IA (cursos, profesores, serie, dominios). */
  public static final String AI_CONSUMPTION = "llm.ai-consumption";
  /** Curso &gt; Consumo IA (dominios, proveedores, gasto por alumno). */
  public static final String COURSE_AI_CONSUMPTION = "llm.course-ai-consumption";
  /** Curso &gt; Créditos IA (créditos por alumno, físico). */
  public static final String COURSE_AI_CREDITS = "llm.course-ai-credits";
  /** Audiencia de las tablas de curso: los alumnos no las ven. */
  static final String COURSE_STAFF = "course_staff";
  /** Audiencia de las tablas de plataforma. */
  static final String PLATFORM_ADMINS = "platform_admins";
  /** Productor del sobre, como los demás eventos de {@code llm.events}. */
  private static final String PRODUCER = "llm-service";
  /** Bitácora de señales descartadas; nunca lleva datos de negocio. */
  private static final Logger LOG = LoggerFactory.getLogger(ResourceChangedSignals.class);

  /** Inserta la señal de curso salvo que ya haya una igual sin publicar. La
   * organización sale de {@code llm.course_organizations}; un curso sin dueño
   * no emite (notificaciones no podría resolver a quién mandarla). */
  private static final String COURSE_SQL = """
      insert into llm.event_outbox
        (event_id, topic, message_key, event_type, producer, occurred_at, payload, request_id, traceparent,
         organization_id)
      select ?, ?, ?, ?, ?, clock_timestamp(),
        jsonb_build_object('resource', ?::text, 'scope', jsonb_build_object('course_id', ?::text),
          'audience', ?::text), ?, ?, o.organization_id
      from (select %s as organization_id) o
      where o.organization_id is not null
        and not exists (select 1 from llm.event_outbox p where p.published_at is null
          and p.attempts < ? and p.event_type = ? and p.message_key = ?
          for key share of p skip locked)
      """.formatted(EventOutboxRepository.ORGANIZATION_OF_COURSE_SQL);

  /** Inserta la señal de plataforma: sin organización y con scope vacío. */
  private static final String PLATFORM_SQL = """
      insert into llm.event_outbox
        (event_id, topic, message_key, event_type, producer, occurred_at, payload, request_id, traceparent)
      select ?, ?, ?, ?, ?, clock_timestamp(),
        jsonb_build_object('resource', ?::text, 'scope', '{}'::jsonb, 'audience', ?::text), ?, ?
      where not exists (select 1 from llm.event_outbox p where p.published_at is null
          and p.attempts < ? and p.event_type = ? and p.message_key = ?
          for key share of p skip locked)
      """;

  private ResourceChangedSignals() {
  }

  /** Marca el cambio de una tabla de plataforma.
   * @param jdbc acceso a la base propia, el mismo de la escritura
   * @param resource recurso, por ejemplo {@link #AI_CONSUMPTION} */
  public static void platform(JdbcTemplate jdbc, String resource) {
    mark(jdbc, new Signal(resource, null));
  }

  /** Marca el cambio de una tabla de curso. Sin curso no hace nada.
   * @param jdbc acceso a la base propia, el mismo de la escritura
   * @param resource recurso, por ejemplo {@link #COURSE_AI_CREDITS}
   * @param courseCohortId cohorte del cambio, o {@code null} */
  public static void course(JdbcTemplate jdbc, String resource, UUID courseCohortId) {
    if (courseCohortId != null) {
      mark(jdbc, new Signal(resource, courseCohortId));
    }
  }

  /** Marca una llamada a la IA registrada o asentada: cambia el consumo de
   * plataforma y, si tiene cohorte, el del curso.
   * @param jdbc acceso a la base propia
   * @param courseCohortId cohorte de la llamada, o {@code null} */
  public static void aiCall(JdbcTemplate jdbc, UUID courseCohortId) {
    platform(jdbc, AI_CONSUMPTION);
    course(jdbc, COURSE_AI_CONSUMPTION, courseCohortId);
  }

  /** Marca un movimiento de créditos de la cohorte.
   * @param jdbc acceso a la base propia
   * @param courseCohortId cohorte del movimiento, o {@code null} */
  public static void credits(JdbcTemplate jdbc, UUID courseCohortId) {
    course(jdbc, COURSE_AI_CREDITS, courseCohortId);
  }

  private static void mark(JdbcTemplate jdbc, Signal signal) {
    if (!TransactionSynchronizationManager.isSynchronizationActive()) {
      write(jdbc, signal);
      return;
    }
    // La lista es la de la transacción actual: una REQUIRES_NEW tiene la suya,
    // así que su señal se escribe con su propio commit.
    for (TransactionSynchronization registered : TransactionSynchronizationManager.getSynchronizations()) {
      if (registered instanceof Pending pending) {
        pending.add(signal);
        return;
      }
    }
    Pending pending = new Pending(jdbc);
    pending.add(signal);
    TransactionSynchronizationManager.registerSynchronization(pending);
  }

  // La señal nunca frena el cambio que la originó: dentro de una transacción
  // va en un savepoint (en Postgres un insert fallido aborta la transacción
  // entera) y, si falla, se descarta solo la señal y queda en el log.
  static void write(JdbcTemplate jdbc, Signal signal) {
    try {
      if (TransactionSynchronizationManager.isActualTransactionActive()) {
        jdbc.execute((ConnectionCallback<Void>) connection -> {
          Savepoint savepoint = connection.setSavepoint();
          try {
            insert(jdbc, signal);
          } catch (DataAccessException failure) {
            connection.rollback(savepoint);
            throw failure;
          }
          connection.releaseSavepoint(savepoint);
          return null;
        });
      } else {
        insert(jdbc, signal);
      }
    } catch (DataAccessException failure) {
      LOG.warn("No se pudo encolar RESOURCE_CHANGED; la tabla no se refresca sola [resource={}]",
          signal.resource(), failure);
    }
  }

  private static void insert(JdbcTemplate jdbc, Signal signal) {
    String requestId = valid(TraceContext.REQUEST_ID_MDC_KEY, TraceContext::isValidRequestId);
    String traceparent = valid(TraceContext.TRACEPARENT_MDC_KEY, TraceContext::isValidTraceparent);
    String key = signal.messageKey();
    if (signal.courseCohortId() == null) {
      jdbc.update(PLATFORM_SQL, UUID.randomUUID(), KafkaTopics.LLM_EVENTS, key, EVENT_TYPE, PRODUCER,
          signal.resource(), PLATFORM_ADMINS, requestId, traceparent,
          EventOutboxRepository.MAX_PUBLISH_ATTEMPTS, EVENT_TYPE, key);
    } else {
      String course = signal.courseCohortId().toString();
      jdbc.update(COURSE_SQL, UUID.randomUUID(), KafkaTopics.LLM_EVENTS, key, EVENT_TYPE, PRODUCER,
          signal.resource(), course, COURSE_STAFF, requestId, traceparent, course,
          EventOutboxRepository.MAX_PUBLISH_ATTEMPTS, EVENT_TYPE, key);
    }
  }

  private static String valid(String mdcKey, Predicate<String> check) {
    String value = MDC.get(mdcKey);
    return value != null && check.test(value) ? value : null;
  }

  /** Una señal pendiente.
   * @param resource recurso que cambió
   * @param courseCohortId cohorte, o {@code null} si es de plataforma */
  record Signal(String resource, UUID courseCohortId) {
    /** @return clave de partición: el recurso y su alcance */
    String messageKey() {
      return courseCohortId == null ? resource : resource + ":" + courseCohortId;
    }
  }

  /** Señales de una transacción, escritas antes de su commit. */
  static final class Pending implements TransactionSynchronization {
    /** Acceso a la base de la transacción. */
    private final JdbcTemplate jdbc;
    /** Sin repetidos y en orden de llegada. */
    private final Set<Signal> marked = new LinkedHashSet<>();

    Pending(JdbcTemplate jdbcParam) {
      this.jdbc = jdbcParam;
    }

    void add(Signal signal) {
      marked.add(signal);
    }

    Set<Signal> signals() {
      return marked;
    }

    /** {@inheritDoc} */
    @Override
    public void beforeCommit(boolean readOnly) {
      if (readOnly) {
        return;
      }
      for (Signal signal : marked) {
        write(jdbc, signal);
      }
    }
  }
}
