package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyActivationPort;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Adaptador JDBC de las activaciones de la key personal por curso (V175). */
@Repository
public class PersonalKeyActivationRepository implements PersonalKeyActivationPort {
  /** Activación con su modelo y su key. */
  private static final String SELECT =
      "select a.owner_user_id,a.course_cohort_id,a.function,a.updated_at,d.id deployment_id,d.provider_key,"
          + "d.model_id,d.model_version,d.state::text deployment_state,d.candidate_archived_at is not null archived,"
          + "c.id credential_id,c.display_name,c.state::text credential_state,c.owner_user_id credential_owner"
          + " from llm.personal_key_course_activation a"
          + " join llm.model_deployments d on d.id=a.model_deployment_id"
          + " join llm.provider_credentials c on c.id=d.credential_id"
          + " where a.enabled and a.course_cohort_id=?";

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam plantilla JDBC del datasource propio del servicio */
  public PersonalKeyActivationRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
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
  // la anterior.
  /** {@inheritDoc} */
  @Transactional
  @Override
  public void put(UUID owner, UUID course, PersonalKeyUse use, UUID deploymentId) {
    if (use.sharedByCourse()) {
      jdbc.query("select pg_advisory_xact_lock(hashtextextended(?,0))", rs -> { },
          "personal-key:" + use.wire() + ":" + course);
      jdbc.update("delete from llm.personal_key_course_activation where course_cohort_id=? and function=?",
          course, use.wire());
    }
    jdbc.update(
        "insert into llm.personal_key_course_activation(owner_user_id,course_cohort_id,function,model_deployment_id)"
            + " values(?,?,?,?) on conflict (owner_user_id,course_cohort_id,function)"
            + " do update set model_deployment_id=excluded.model_deployment_id,enabled=true,updated_at=now()",
        owner, course, use.wire(), deploymentId);
  }

  /** {@inheritDoc} */
  @Override
  public boolean delete(UUID course, PersonalKeyUse use, UUID owner) {
    if (use.sharedByCourse()) {
      return jdbc.update("delete from llm.personal_key_course_activation where course_cohort_id=? and function=?",
          course, use.wire()) > 0;
    }
    return jdbc.update("delete from llm.personal_key_course_activation"
        + " where course_cohort_id=? and function=? and owner_user_id=?", course, use.wire(), owner) > 0;
  }

  /** {@inheritDoc} */
  @Override
  public int deleteByCredential(UUID credentialId) {
    return jdbc.update("delete from llm.personal_key_course_activation a using llm.model_deployments d"
        + " where d.id=a.model_deployment_id and d.credential_id=?", credentialId);
  }

  /** {@inheritDoc} */
  @Override
  public int deleteByDeployment(UUID deploymentId) {
    return jdbc.update("delete from llm.personal_key_course_activation where model_deployment_id=?", deploymentId);
  }

  /** {@inheritDoc} */
  @Override
  public BigDecimal personalKeySpend(UUID course, UUID student) {
    BigDecimal spent = jdbc.queryForObject("select coalesce(sum(cost_usd),0) from llm.ai_call_log"
        + " where course_cohort_id=? and user_id=? and credential_scope='USER'"
        + " and domain in ('tutor','agent','evaluator') and function_key <> 'CALIBRATION'",
        BigDecimal.class, course, student);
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
        PersonalKeyUse.parse(rs.getString("function")), model, rs.getTimestamp("updated_at").toInstant());
  }
}
