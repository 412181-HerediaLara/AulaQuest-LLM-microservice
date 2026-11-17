package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyActivationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.TeacherNoticePort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Adaptador JDBC de las activaciones de la key personal por curso (V175, V261). */
@Repository
public class PersonalKeyActivationRepository implements PersonalKeyActivationPort {
  /** Activación con su modelo y su key. */
  private static final String SELECT =
      "select a.owner_user_id,a.course_cohort_id,a.function,a.updated_at,a.student_cap_usd,a.student_cap_period,"
          + "a.terms_version,a.terms_accepted_at,d.id deployment_id,d.provider_key,"
          + "d.model_id,d.model_version,d.state::text deployment_state,d.candidate_archived_at is not null archived,"
          + "c.id credential_id,c.display_name,c.state::text credential_state,c.owner_user_id credential_owner"
          + " from llm.personal_key_course_activation a"
          + " join llm.model_deployments d on d.id=a.model_deployment_id"
          + " join llm.provider_credentials c on c.id=d.credential_id"
          + " where a.enabled and a.course_cohort_id=?";

  /** Evento o motivo de la baja lógica. */
  private static final String EVENT_ACTIVATED = "ACTIVATED";
  /** Evento o motivo de la baja lógica. */
  private static final String EVENT_REPLACED = "REPLACED";
  /** Evento o motivo de la baja lógica. */
  private static final String EVENT_DEACTIVATED = "DEACTIVATED";
  /** Evento del cambio de tope por alumno. */
  private static final String EVENT_CAP_CHANGED = "CAP_CHANGED";
  /** Evento o motivo de la baja lógica. */
  private static final String EVENT_AUTO_DEACTIVATED = "AUTO_DEACTIVATED";
  /** Evento o motivo de la baja lógica. */
  private static final String REASON_REPLACED = "REPLACED_BY_NEW_ACTIVATION";
  /** Evento o motivo de la baja lógica. */
  private static final String REASON_DEACTIVATED = "DEACTIVATED_BY_USER";
  /** Evento o motivo de la baja lógica. */
  private static final String REASON_KEY_REMOVED = "KEY_REMOVED";
  /** Evento o motivo de la baja lógica. */
  private static final String REASON_MODEL_REMOVED = "MODEL_REMOVED";

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;
  /** Avisos in-app al dueño de la activación, o {@code null}. */
  private TeacherNoticePort notices;

  /** @param jdbcParam plantilla JDBC del datasource propio del servicio */
  public PersonalKeyActivationRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** @param noticesParam avisos in-app al dueño de la activación */
  @Autowired(required = false)
  void setNotices(TeacherNoticePort noticesParam) {
    this.notices = noticesParam;
  }

  /** {@inheritDoc} */
  @Override
  public Optional<Activation> find(UUID course, PersonalKeyUse use, UUID owner) {
    if (use.sharedByCourse()) {
      return jdbc.query(SELECT + " and a.function=?", (rs, row) -> activation(rs), course, use.wire())
          .stream().findFirst();
    }
    return jdbc.query(SELECT + " and a.function=? and a.owner_user_id=?", (rs, row) -> activation(rs), course,
        use.wire(), owner).stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public List<Activation> findAll(UUID course) {
    return jdbc.query(SELECT, (rs, row) -> activation(rs), course);
  }

  // Un uso por curso (el tutor, el agente...) es uno solo: el lock serializa
  // dos docentes que lo activan a la vez y la última activación reemplaza a
  // la anterior, que queda desactivada (baja lógica) con su evento REPLACED.
  /** {@inheritDoc} */
  @Transactional
  @Override
  public void put(UUID owner, UUID course, PersonalKeyUse use, UUID deploymentId, Settings settings) {
    jdbc.query("select pg_advisory_xact_lock(hashtextextended(?,0))", rs -> { },
        "personal-key:" + use.wire() + ":" + course + (use.sharedByCourse() ? "" : ":" + owner));
    var current = jdbc.query("select owner_user_id,model_deployment_id from llm.personal_key_course_activation"
        + " where enabled and course_cohort_id=? and function=?" + (use.sharedByCourse() ? "" : " and owner_user_id=?"),
        (rs, row) -> new Held(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class)),
        use.sharedByCourse() ? new Object[] {course, use.wire()} : new Object[] {course, use.wire(), owner});
    if (current.stream().anyMatch(held -> held.owner().equals(owner) && held.deployment().equals(deploymentId))) {
      jdbc.update("update llm.personal_key_course_activation set updated_at=now(),student_cap_usd=?,"
          + "student_cap_period=?,terms_version=?,terms_accepted_at=? where enabled"
          + " and course_cohort_id=? and function=? and owner_user_id=?", settings.studentCapUsd(),
          settings.studentCapPeriod(), settings.termsVersion(), timestamp(settings.termsAcceptedAt()), course,
          use.wire(), owner);
      return;
    }
    if (!current.isEmpty()) {
      var replaced = closeAll("a.course_cohort_id=? and a.function=?"
          + (use.sharedByCourse() ? "" : " and a.owner_user_id=?"),
          use.sharedByCourse() ? new Object[] {course, use.wire()} : new Object[] {course, use.wire(), owner},
          owner, REASON_REPLACED, EVENT_REPLACED);
      // Quien se reemplaza a sí mismo no recibe aviso.
      replaced.stream().filter(closed -> !closed.owner().equals(owner)).forEach(closed -> announce(
          n -> n.keyReplaced(course, use.function(), closed.owner(),
              closed.deactivatedAt())));
    }
    jdbc.query("insert into llm.personal_key_course_activation(owner_user_id,course_cohort_id,function,"
        + "model_deployment_id,student_cap_usd,student_cap_period,terms_version,terms_accepted_at)"
        + " values(?,?,?,?,?,?,?,?) returning organization_id", rs -> {
          recordEvent(new Event(EVENT_ACTIVATED, rs.getObject(1, UUID.class), course, use.wire(), owner,
              deploymentId, owner, null));
        }, owner, course, use.wire(), deploymentId, settings.studentCapUsd(), settings.studentCapPeriod(),
        settings.termsVersion(), timestamp(settings.termsAcceptedAt()));
  }

  /** {@inheritDoc} */
  @Transactional
  @Override
  public boolean updateStudentCap(UUID course, PersonalKeyUse use, UUID owner, BigDecimal capUsd, String capPeriod) {
    var changed = jdbc.query("update llm.personal_key_course_activation set student_cap_usd=?,student_cap_period=?,"
        + "updated_at=now() where enabled and course_cohort_id=? and function=? and owner_user_id=?"
        + " returning organization_id,model_deployment_id",
        (rs, row) -> new Held(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class)),
        capUsd, capPeriod, course, use.wire(), owner);
    // En Held el primer componente es acá la organización de la activación.
    changed.forEach(c -> recordEvent(new Event(EVENT_CAP_CHANGED, c.owner(), course, use.wire(), owner,
        c.deployment(), owner, capUsd == null ? "STUDENT_CAP_REMOVED" : capUsd.toPlainString() + " " + capPeriod)));
    return !changed.isEmpty();
  }

  /** {@inheritDoc} */
  @Transactional
  @Override
  public Optional<Deactivated> deactivateAs(UUID course, PersonalKeyUse use, UUID owner, UUID actor, String reason) {
    boolean byOwner = !use.sharedByCourse() && owner != null;
    var closed = closeAll("a.course_cohort_id=? and a.function=?" + (byOwner ? " and a.owner_user_id=?" : ""),
        byOwner ? new Object[] {course, use.wire(), owner} : new Object[] {course, use.wire()}, actor, reason,
        EVENT_DEACTIVATED);
    return closed.stream().findFirst().map(c -> new Deactivated(c.course(), c.function(), c.owner(),
        c.deactivatedAt(), actor, reason));
  }

  private static Timestamp timestamp(Instant instant) {
    return instant == null ? null : Timestamp.from(instant);
  }

  /** {@inheritDoc} */
  @Transactional
  @Override
  public boolean delete(UUID course, PersonalKeyUse use, UUID owner) {
    String where = "a.course_cohort_id=? and a.function=?" + (use.sharedByCourse() ? "" : " and a.owner_user_id=?");
    Object[] args = use.sharedByCourse() ? new Object[] {course, use.wire()}
        : new Object[] {course, use.wire(), owner};
    return deactivate(where, args, owner, REASON_DEACTIVATED, EVENT_DEACTIVATED) > 0;
  }

  /** {@inheritDoc} */
  @Transactional
  @Override
  public int deleteByCredential(UUID credentialId) {
    return autoDeactivate("a.model_deployment_id in (select d.id from llm.model_deployments d"
        + " where d.credential_id=?)", new Object[] {credentialId}, REASON_KEY_REMOVED);
  }

  /** {@inheritDoc} */
  @Transactional
  @Override
  public int deleteByDeployment(UUID deploymentId) {
    return autoDeactivate("a.model_deployment_id=?", new Object[] {deploymentId}, REASON_MODEL_REMOVED);
  }

  // Baja por quitar key o modelo: avisa al dueño (adenda §6.4).
  private int autoDeactivate(String where, Object[] args, String reason) {
    var closed = closeAll(where, args, null, reason, EVENT_AUTO_DEACTIVATED);
    closed.forEach(c -> announce(n -> n.keyAutoDeactivated(c.course(),
        PersonalKeyUse.parse(c.function()).function(), c.owner(), TeacherNoticePort.AutoDeactivation.MODEL_REMOVED,
        c.deactivatedAt())));
    return closed.size();
  }

  private void announce(Consumer<TeacherNoticePort> notice) {
    if (notices != null) {
      notice.accept(notices);
    }
  }

  // Baja lógica: la fila queda con quién, cuándo y por qué, y se escribe su evento.
  // Sin actor (la causa es quitar la key o el modelo) la da de baja su dueño.
  private int deactivate(String where, Object[] args, UUID actor, String reason, String eventType) {
    return closeAll(where, args, actor, reason, eventType).size();
  }

  private List<Closed> closeAll(String where, Object[] args, UUID actor, String reason, String eventType) {
    var params = new ArrayList<>();
    params.add(actor);
    params.add(reason);
    params.addAll(List.of(args));
    var closed = jdbc.query("update llm.personal_key_course_activation a set enabled=false,updated_at=now(),"
        + "deactivated_at=now(),deactivated_by=coalesce(?,a.owner_user_id),deactivation_reason=?"
        + " where a.enabled and " + where
        + " returning a.organization_id,a.course_cohort_id,a.function,a.owner_user_id,a.model_deployment_id,"
        + "a.deactivated_at",
        (rs, row) -> new Closed(rs.getObject("organization_id", UUID.class),
            rs.getObject("course_cohort_id", UUID.class), rs.getString("function"),
            rs.getObject("owner_user_id", UUID.class), rs.getObject("model_deployment_id", UUID.class),
            rs.getTimestamp("deactivated_at").toInstant()),
        params.toArray());
    closed.forEach(c -> recordEvent(new Event(eventType, c.organization(), c.course(), c.function(), c.owner(),
        c.deployment(), actor == null ? c.owner() : actor, reason)));
    return closed;
  }

  private void recordEvent(Event e) {
    jdbc.update("insert into llm.personal_key_activation_events(event_type,organization_id,course_cohort_id,"
        + "function,owner_user_id,model_deployment_id,actor_user_id,reason) values(?,?,?,?,?,?,?,?)",
        e.type(), e.organization(), e.course(), e.function(), e.owner(), e.deployment(), e.actor(), e.reason());
  }

  private record Event(String type, UUID organization, UUID course, String function, UUID owner, UUID deployment,
      UUID actor, String reason) { }

  private record Held(UUID owner, UUID deployment) { }

  private record Closed(UUID organization, UUID course, String function, UUID owner, UUID deployment,
      Instant deactivatedAt) { }

  /** {@inheritDoc} */
  @Override
  public BigDecimal personalKeySpend(UUID course, UUID student) {
    return personalKeySpend(course, student, null);
  }

  /** {@inheritDoc} */
  @Override
  public BigDecimal personalKeySpend(UUID course, UUID student, Instant since) {
    BigDecimal spent = jdbc.queryForObject("select coalesce(sum(cost_usd),0) from llm.ai_call_log"
        + " where course_cohort_id=? and user_id=? and credential_scope='USER'"
        + " and domain in ('tutor','agent','evaluator') and function_key <> 'CALIBRATION'"
        + (since == null ? "" : " and occurred_at>=?"),
        BigDecimal.class, since == null ? new Object[] {course, student}
            : new Object[] {course, student, Timestamp.from(since)});
    return spent == null ? BigDecimal.ZERO : spent;
  }

  /** {@inheritDoc} */
  @Override
  public Optional<BigDecimal> studentAllocation(UUID course, UUID student) {
    return jdbc.query("select allocated_usd from llm.student_ai_allocation where course_cohort_id=? and student_id=?"
        + " order by created_at desc, id desc limit 1", (rs, row) -> rs.getBigDecimal(1), course, student)
        .stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public Optional<Instant> lastFailure(UUID course, UUID credentialId, Instant since) {
    Timestamp last = jdbc.queryForObject("select max(occurred_at) from llm.ai_call_log where course_cohort_id=?"
        + " and credential_id=? and outcome not in ('OK','VALID') and occurred_at>=?",
        Timestamp.class, course, credentialId, Timestamp.from(since));
    return Optional.ofNullable(last).map(Timestamp::toInstant);
  }

  /** {@inheritDoc} */
  @Override
  public Map<UUID, Instant> lastFailures(UUID course, Collection<UUID> credentialIds, Instant since) {
    if (credentialIds.isEmpty()) {
      return Map.of();
    }
    var placeholders = String.join(",", Collections.nCopies(credentialIds.size(), "?"));
    var args = new ArrayList<>(credentialIds.size() + 2);
    args.add(course);
    args.addAll(credentialIds);
    args.add(Timestamp.from(since));
    return jdbc.query("select credential_id, max(occurred_at) last_failure from llm.ai_call_log"
        + " where course_cohort_id=? and credential_id in (" + placeholders + ")"
        + " and outcome not in ('OK','VALID') and occurred_at>=? group by credential_id",
        rs -> {
          Map<UUID, Instant> failures = new HashMap<>();
          while (rs.next()) {
            failures.put(rs.getObject(1, UUID.class), rs.getTimestamp(2).toInstant());
          }
          return failures;
        }, args.toArray());
  }

  private static Activation activation(ResultSet rs) throws SQLException {
    var deployment = new ModelDeploymentSummary(rs.getObject("deployment_id", UUID.class),
        rs.getString("provider_key"), rs.getString("model_id"), rs.getString("model_version"),
        rs.getString("deployment_state"));
    var model = new Model(deployment, rs.getBoolean("archived"), rs.getObject("credential_id", UUID.class),
        rs.getString("display_name"), rs.getString("credential_state"), rs.getObject("credential_owner", UUID.class));
    return new Activation(rs.getObject("owner_user_id", UUID.class), rs.getObject("course_cohort_id", UUID.class),
        PersonalKeyUse.parse(rs.getString("function")), model, rs.getTimestamp("updated_at").toInstant(),
        new Settings(rs.getBigDecimal("student_cap_usd"), rs.getString("student_cap_period"),
            rs.getString("terms_version"), rs.getTimestamp("terms_accepted_at") == null ? null
                : rs.getTimestamp("terms_accepted_at").toInstant()));
  }
}
