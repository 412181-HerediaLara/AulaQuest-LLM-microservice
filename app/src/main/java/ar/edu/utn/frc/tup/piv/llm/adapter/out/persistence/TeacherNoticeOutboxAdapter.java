package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.TeacherNoticeRecipients.Holder;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FallbackSpendPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.TeacherNoticePort;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionMode;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.EventOutboxRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

// NO usa NotificationOutboxAdapter ni NotificationRequest: publican a
// notification-events, el tópico viejo que no llega a la campana.
// El event_id es un hash de tipo, destinatario y hecho: no se repite.
// No desplegar hasta que tpi-notifications tenga N1 (PR #427, V137):
// sin sus plantillas el consumidor descarta estos eventos.
/** Escribe los avisos in-app a docentes en el outbox, hacia
 * {@code notifications.events} (adenda §6, un evento por destinatario). */
@Repository
public class TeacherNoticeOutboxAdapter implements TeacherNoticePort {
  /** Tópico in-app del bus de la plataforma. */
  public static final String DEFAULT_TOPIC = "notifications.events";
  /** §6.1. */
  public static final String KEY_SUSPENDED = "AI_TEACHER_KEY_SUSPENDED";
  /** §6.2. */
  public static final String KEY_NO_BALANCE = "AI_TEACHER_KEY_NO_BALANCE";
  /** §6.3. */
  public static final String KEY_REPLACED = "AI_TEACHER_KEY_REPLACED";
  /** §6.4. */
  public static final String KEY_AUTO_DEACTIVATED = "AI_TEACHER_KEY_AUTO_DEACTIVATED";
  /** §6.5. */
  public static final String FALLBACK_USED = "AI_FALLBACK_USED";
  /** §6.6. */
  public static final String FALLBACK_CAP_REACHED = "AI_FALLBACK_CAP_REACHED";
  /** §6.7. */
  public static final String MODE_CHANGE_SCHEDULED = "AI_FUNCTION_MODE_CHANGE_SCHEDULED";
  /** §6.8. */
  public static final String MODE_CHANGED = "AI_FUNCTION_MODE_CHANGED";
  /** §6.9. */
  public static final String RETURNED_TO_ORGANIZATION = "AI_FUNCTION_RETURNED_TO_ORGANIZATION";
  /** §6.10. */
  public static final String GRADING_MOVED_TO_MANUAL = "AI_GRADING_MOVED_TO_MANUAL";

  /** Logger del adaptador; nunca recibe datos de alumnos. */
  private static final Logger LOG = LoggerFactory.getLogger(TeacherNoticeOutboxAdapter.class);
  /** Clave del período de por vida del curso. */
  private static final String COURSE_PERIOD = "COURSE";
  /** Productor del sobre. */
  private static final String PRODUCER = "llm-service";
  /** Zona de las fechas que ve el docente, como los demás avisos de la plataforma. */
  private static final ZoneId LABEL_ZONE = ZoneId.of("America/Argentina/Buenos_Aires");
  /** Día del uso, sin hora. */
  private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");
  /** Fecha con hora, para fines de suspensión. */
  private static final DateTimeFormatter MOMENT = DateTimeFormatter.ofPattern("dd/MM 'a las' HH:mm");

  /** Outbox del servicio. */
  private final JdbcTemplate jdbc;
  /** Serializador del cuerpo, con los nombres en snake_case. */
  private final ObjectMapper mapper;
  /** Destinatarios, que salen de las activaciones. */
  private final TeacherNoticeRecipients recipients;
  /** Reloj del aviso. */
  private final Clock clock;
  /** Tópico de destino. */
  private final String topic;

  /** @param jdbcParam acceso a la base de llm-service
   * @param mapperParam serializador de la aplicación
   * @param recipientsParam de dónde salen los destinatarios
   * @param clockParam reloj
   * @param topicParam tópico in-app, {@code notifications.events} por defecto */
  @Autowired
  public TeacherNoticeOutboxAdapter(JdbcTemplate jdbcParam, ObjectMapper mapperParam,
      TeacherNoticeRecipients recipientsParam, Clock clockParam,
      @Value("${llm.notifications.in-app-topic:" + DEFAULT_TOPIC + "}") String topicParam) {
    this.jdbc = jdbcParam;
    this.mapper = EventOutboxRepository.snakeCasePayloadMapper(mapperParam);
    this.recipients = recipientsParam;
    this.clock = clockParam;
    this.topic = topicParam;
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public int keySuspended(UUID credentialId, UUID suspensionId, Instant until) {
    String label = until == null ? null : MOMENT.format(until.atZone(LABEL_ZONE));
    return forEach(recipients.usingCredential(credentialId), holder -> write(KEY_SUSPENDED, holder.organization(),
        holder.owner(), key(suspensionId, holder.course(), holder.function()),
        TeacherNoticePayload.to(holder.owner().toString()).function(functionName(holder.function()))
            .suspendedUntil(label)));
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public int keyWithoutBalance(UUID credentialId, UUID suspensionId) {
    return forEach(recipients.usingCredential(credentialId), holder -> write(KEY_NO_BALANCE, holder.organization(),
        holder.owner(), key(suspensionId, holder.course(), holder.function()),
        TeacherNoticePayload.to(holder.owner().toString()).function(functionName(holder.function()))));
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public int keyReplaced(UUID courseId, ModelFunction function, UUID previousOwner, Instant replacedAt) {
    return write(KEY_REPLACED, organizationOf(courseId), previousOwner, key(courseId, wire(function), replacedAt),
        TeacherNoticePayload.to(previousOwner.toString()).function(functionName(wire(function)))) ? 1 : 0;
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public int keyAutoDeactivated(UUID courseId, ModelFunction function, UUID owner, AutoDeactivation reason,
      Instant deactivatedAt) {
    return write(KEY_AUTO_DEACTIVATED, organizationOf(courseId), owner, key(courseId, wire(function), deactivatedAt),
        TeacherNoticePayload.to(owner.toString()).function(functionName(wire(function)))
            .reason(reasonLabel(reason))) ? 1 : 0;
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public int fallbackUsed(FallbackSpendPort.Key spendKey) {
    String function = wire(spendKey.function());
    Instant now = clock.instant();
    // Un aviso por curso, función y día (hora de Argentina).
    String day = DAY.format(now.atZone(LABEL_ZONE));
    return owned(spendKey.courseCohortId(), function, owner -> write(FALLBACK_USED, spendKey.organizationId(),
        owner, key(spendKey.courseCohortId(), function, day),
        TeacherNoticePayload.to(owner.toString()).function(functionName(function)).date(day)));
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public int fallbackCapReached(FallbackSpendPort.Key spendKey, BigDecimal capUsd) {
    String function = wire(spendKey.function());
    return owned(spendKey.courseCohortId(), function, owner -> write(FALLBACK_CAP_REACHED,
        spendKey.organizationId(), owner, key(spendKey.courseCohortId(), function, spendKey.periodKey()),
        TeacherNoticePayload.to(owner.toString()).function(functionName(function))
            .cap(capUsd.setScale(2, RoundingMode.HALF_UP).toPlainString(), periodLabel(spendKey.periodKey()))));
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public int modeChangeScheduled(UUID organizationId, ModelFunction function, FunctionMode newMode,
      Instant effectiveAt, UUID requestedBy) {
    String function0 = wire(function);
    String effective = DAY.format(effectiveAt.atZone(LABEL_ZONE));
    return modeNotice(MODE_CHANGE_SCHEDULED, organizationId, function0, requestedBy,
        newMode + "@" + effectiveAt,
        recipient -> TeacherNoticePayload.to(recipient.toString()).function(functionName(function0))
            .mode(modeLabel(newMode), effective));
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public int modeChanged(UUID organizationId, ModelFunction function, FunctionMode newMode, UUID requestedBy,
      int policyVersion) {
    String function0 = wire(function);
    return modeNotice(MODE_CHANGED, organizationId, function0, requestedBy, "v" + policyVersion,
        recipient -> TeacherNoticePayload.to(recipient.toString()).function(functionName(function0))
            .mode(modeLabel(newMode), null));
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public int returnedToOrganization(UUID organizationId, ModelFunction function, int policyVersion) {
    String function0 = wire(function);
    return forEach(recipients.ofFunction(organizationId, function0, true), holder -> write(
        RETURNED_TO_ORGANIZATION, organizationId, holder.owner(), key(policyVersion, holder.course(), function0),
        TeacherNoticePayload.to(holder.owner().toString()).function(functionName(function0))));
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public int courseModeChanged(TeacherNoticePort.CourseModeChange change) {
    UUID organizationId = change.organizationId();
    UUID courseId = change.courseId();
    ModelFunction function = change.function();
    FunctionMode mode = change.mode();
    int policyVersion = change.policyVersion();
    Instant effectiveAt = change.effectiveAt();
    String function0 = wire(function);
    boolean scheduled = effectiveAt != null && effectiveAt.isAfter(clock.instant());
    String type = scheduled ? MODE_CHANGE_SCHEDULED : MODE_CHANGED;
    String date = scheduled ? DAY.format(effectiveAt.atZone(LABEL_ZONE)) : null;
    int written = 0;
    for (UUID owner : recipients.ownersOfPolicy(organizationId, courseId, function)) {
      if (write(type, organizationId, owner, key(courseId, function0, policyVersion),
          TeacherNoticePayload.to(owner.toString()).function(functionName(function0)).mode(modeLabel(mode), date))) {
        written++;
      }
    }
    return written;
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public int gradingMovedToManual(UUID organizationId, UUID courseId, ModelFunction function, int pendingCount,
      String batchId) {
    String function0 = wire(function);
    UUID organization = organizationId != null ? organizationId : organizationOf(courseId);
    return owned(courseId, function0, owner -> write(GRADING_MOVED_TO_MANUAL, organization, owner,
        key(courseId, function0, batchId), TeacherNoticePayload.to(owner.toString()).pending(pendingCount)));
  }

  // Organización dueña del curso, como en el resto del outbox.
  private UUID organizationOf(UUID courseId) {
    return jdbc.queryForObject("select " + EventOutboxRepository.ORGANIZATION_OF_COURSE_SQL, UUID.class,
        courseId.toString());
  }

  // Dueños de la función en la organización (también los dados de baja, C18) y
  // el ADMIN que pidió el cambio, sin repetir a quien sea las dos cosas.
  private int modeNotice(String type, UUID organizationId, String function, UUID admin, Object changeId,
      Function<UUID, TeacherNoticePayload> payload) {
    Set<UUID> sent = new HashSet<>();
    int written = forEach(recipients.ofFunction(organizationId, function, false), holder -> {
      return sent.add(holder.owner()) && write(type, organizationId, holder.owner(),
          key(changeId, function), payload.apply(holder.owner()));
    });
    if (admin != null && sent.add(admin) && write(type, organizationId, admin, key(changeId, function),
        payload.apply(admin))) {
      written++;
    }
    return written;
  }

  private int owned(UUID courseId, String function, Function<UUID, Boolean> notice) {
    Optional<UUID> owner = recipients.ownerOf(courseId, function);
    if (owner.isEmpty()) {
      LOG.info("Sin dueño de activación para avisar [curso={}, funcion={}]", courseId, function);
      return 0;
    }
    return notice.apply(owner.get()) ? 1 : 0;
  }

  private static int forEach(List<Holder> holders, Predicate<Holder> notice) {
    int written = 0;
    for (Holder holder : holders) {
      if (notice.test(holder)) {
        written++;
      }
    }
    return written;
  }

  // Un evento por destinatario. La fila ya existente (mismo event_id) no se
  // repite: on conflict do nothing.
  private boolean write(String type, UUID organizationId, UUID recipient, String factKey,
      TeacherNoticePayload payload) {
    UUID eventId = eventId(type, recipient, factKey);
    return jdbc.update("insert into llm.event_outbox (event_id, topic, message_key, event_type, producer,"
        + " occurred_at, payload, request_id, traceparent, organization_id)"
        + " values (?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?) on conflict (event_id) do nothing",
        eventId, topic, recipient.toString(), type, PRODUCER, Timestamp.from(clock.instant()), json(payload),
        valid(TraceContext.REQUEST_ID_MDC_KEY, TraceContext::isValidRequestId),
        valid(TraceContext.TRACEPARENT_MDC_KEY, TraceContext::isValidTraceparent), organizationId) == 1;
  }

  /** Hash determinístico del tipo, el destinatario y la clave del hecho.
   * @param type tipo de aviso
   * @param recipient destinatario
   * @param factKey claves del hecho que origina el aviso
   * @return el mismo {@code event_id} cada vez que se escribe el mismo hecho */
  static UUID eventId(String type, UUID recipient, String factKey) {
    return UUID.nameUUIDFromBytes(
        ("llm.teacher-notice.v1/" + type + "/" + recipient + "/" + factKey).getBytes(StandardCharsets.UTF_8));
  }

  private static String key(Object... parts) {
    StringBuilder joined = new StringBuilder();
    for (Object part : parts) {
      joined.append(joined.length() == 0 ? "" : "|").append(part);
    }
    return joined.toString();
  }

  private String json(TeacherNoticePayload payload) {
    try {
      return mapper.writeValueAsString(payload);
    } catch (JsonProcessingException failure) {
      throw new IllegalStateException("No se pudo serializar el aviso", failure);
    }
  }

  private static String valid(String mdcKey, Predicate<String> check) {
    String value = MDC.get(mdcKey);
    return value != null && check.test(value) ? value : null;
  }

  private static String wire(ModelFunction function) {
    return function.name().toLowerCase(Locale.ROOT);
  }

  // Nombre de la función para el docente (propuesto).
  static String functionName(String function) {
    return switch (function) {
      case "tutor" -> "tutor";
      case "evaluator" -> "evaluador";
      case "moderator" -> "moderador";
      case "generator" -> "generador de preguntas";
      case "authoring" -> "autoría";
      case "embedding" -> "embeddings";
      case "open_answer_grader" -> "corrector de respuestas abiertas";
      case "practical_grader" -> "corrector de prácticos";
      case "agent" -> "@agente";
      default -> function.replace('_', ' ');
    };
  }

  static String modeLabel(FunctionMode mode) {
    return switch (mode) {
      case TEACHER_KEY_ONLY -> "solo con key del docente";
      case OFF -> "apagada";
      case ORGANIZATION -> "con la key de la organización";
    };
  }

  static String reasonLabel(AutoDeactivation reason) {
    return switch (reason) {
      case LEFT_COURSE -> "dejaste el curso";
      case ROLE_CHANGED -> "cambió tu rol en el curso";
      case MODEL_REMOVED -> "se quitó el modelo de la key";
    };
  }

  // La clave del período del ledger: 2026-11, 2026-W46 o COURSE.
  static String periodLabel(String periodKey) {
    if (COURSE_PERIOD.equals(periodKey)) {
      return "este curso";
    }
    return periodKey.contains("-W") ? "esta semana" : "este mes";
  }
}
