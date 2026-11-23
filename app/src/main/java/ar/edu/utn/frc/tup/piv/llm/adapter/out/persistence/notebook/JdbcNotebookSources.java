package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookSourcePort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSource;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSourceKind;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSourceState;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Fuentes propias del cuaderno en PostgreSQL (V271). El archivo original de
 * una fuente queda en {@code notebook_source_uploads} mientras exista. */
@Repository
public class JdbcNotebookSources implements NotebookSourcePort {
  /** Columnas de una fuente. */
  static final String COLUMNS = "id, course_cohort_id, learner_id, kind, name, source_url, state,"
      + " failure_code, created_at, (generated_from_message_id is not null or kind = 'PDF') as generated";
  /** Filtro del dueño: organización, curso y alumno. */
  private static final String OWNER = " where organization_id = ? and course_cohort_id = ?"
      + " and learner_id = ?";
  /** Filtro por organización solo cuando hay una en el scope. */
  private static final String ORGANIZATION_IF_BOUND = " and (?::uuid is null or organization_id = ?)";

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;
  /** Organización del pedido. */
  private final OrganizationScopeContext organizations;

  /** @param jdbcParam plantilla JDBC del datasource propio
   * @param organizationsParam organización del pedido */
  public JdbcNotebookSources(JdbcTemplate jdbcParam, OrganizationScopeContext organizationsParam) {
    this.jdbc = jdbcParam;
    this.organizations = organizationsParam;
  }

  /** {@inheritDoc} */
  @Override
  public List<NotebookSource> list(UUID courseCohortId, UUID learnerId) {
    return jdbc.query("select " + COLUMNS + " from llm.notebook_sources" + OWNER
        + " order by created_at, id", (rs, n) -> map(rs),
        organizations.organizationFilter(), courseCohortId, learnerId);
  }

  /** {@inheritDoc} */
  @Override
  public Optional<NotebookSource> find(UUID id, UUID courseCohortId, UUID learnerId) {
    return jdbc.query("select " + COLUMNS + " from llm.notebook_sources" + OWNER + " and id = ?",
        (rs, n) -> map(rs), organizations.organizationFilter(), courseCohortId, learnerId, id)
        .stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public Optional<NotebookSource> findByHash(UUID courseCohortId, UUID learnerId, String hash) {
    return jdbc.query("select " + COLUMNS + " from llm.notebook_sources" + OWNER
        + " and content_hash = ?", (rs, n) -> map(rs),
        organizations.organizationFilter(), courseCohortId, learnerId, hash).stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public int count(UUID courseCohortId, UUID learnerId) {
    Integer total = jdbc.queryForObject("select count(*) from llm.notebook_sources" + OWNER,
        Integer.class, organizations.organizationFilter(), courseCohortId, learnerId);
    return total == null ? 0 : total;
  }

  /** {@inheritDoc} */
  @Override
  public int countByKind(UUID courseCohortId, UUID learnerId, NotebookSourceKind kind) {
    Integer total = jdbc.queryForObject("select count(*) from llm.notebook_sources" + OWNER + " and kind = ?",
        Integer.class, organizations.organizationFilter(), courseCohortId, learnerId, kind.name());
    return total == null ? 0 : total;
  }

  /** {@inheritDoc} */
  @Override
  public Set<UUID> withOriginal(UUID courseCohortId, UUID learnerId, Collection<UUID> ids) {
    if (ids.isEmpty()) {
      return Set.of();
    }
    return Set.copyOf(jdbc.queryForList("select s.id from llm.notebook_sources s join llm.notebook_source_uploads u"
        + " on u.source_id = s.id where s.organization_id = ? and s.course_cohort_id = ? and s.learner_id = ?"
        + " and s.id = any(?)", UUID.class, organizations.organizationFilter(), courseCohortId, learnerId,
        ids.toArray(UUID[]::new)));
  }

  /** {@inheritDoc} */
  @Override
  public Optional<Original> original(UUID id, UUID courseCohortId, UUID learnerId) {
    return jdbc.query("select s.name, s.media_type, u.bytes from llm.notebook_sources s"
        + " join llm.notebook_source_uploads u on u.source_id = s.id where s.organization_id = ?"
        + " and s.course_cohort_id = ? and s.learner_id = ? and s.id = ?",
        (rs, n) -> new Original(rs.getString("name"), rs.getString("media_type"), rs.getBytes("bytes")),
        organizations.organizationFilter(), courseCohortId, learnerId, id).stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public NotebookSource insert(NewSource source) {
    var content = source.content();
    NotebookSource saved = jdbc.queryForObject("insert into llm.notebook_sources (organization_id,"
        + " course_cohort_id, learner_id, kind, name, source_url, media_type, size_bytes,"
        + " content_hash, request_id, traceparent) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)"
        + " returning " + COLUMNS, (rs, n) -> map(rs), organizations.organizationForWrite(),
        source.courseCohortId(), source.learnerId(), source.kind().name(), source.name(),
        source.sourceUrl(), content.mediaType(),
        content.bytes() == null ? null : (long) content.bytes().length, content.hash(),
        source.trace().requestId(), source.trace().traceparent());
    if (content.bytes() != null) {
      jdbc.update("insert into llm.notebook_source_uploads (source_id, bytes) values (?, ?)",
          saved.id(), content.bytes());
    }
    return saved;
  }

  /** {@inheritDoc} */
  @Override
  @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
  public void lockOwner(UUID courseCohortId, UUID learnerId) {
    jdbc.queryForList("select pg_advisory_xact_lock(hashtextextended(?, 0))",
        "notebook:" + courseCohortId + ":" + learnerId);
  }

  /** {@inheritDoc} */
  @Override
  public boolean rename(UUID id, UUID courseCohortId, UUID learnerId, String name) {
    return jdbc.update("update llm.notebook_sources set name = ?, updated_at = now()" + OWNER
        + " and id = ?", name, organizations.organizationFilter(), courseCohortId, learnerId, id)
        > 0;
  }

  /** {@inheritDoc} */
  @Override
  public boolean requeue(UUID id, UUID courseCohortId, UUID learnerId) {
    return jdbc.update("update llm.notebook_sources set state = 'QUEUED', failure_code = null,"
        + " attempts = 0, next_attempt_at = now(), updated_at = now()" + OWNER
        + " and id = ? and state = 'FAILED'", organizations.organizationFilter(), courseCohortId,
        learnerId, id) > 0;
  }

  /** {@inheritDoc} */
  @Override
  public boolean delete(UUID id, UUID courseCohortId, UUID learnerId) {
    return jdbc.update("delete from llm.notebook_sources" + OWNER + " and id = ?",
        organizations.organizationFilter(), courseCohortId, learnerId, id) > 0;
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public int deleteByCohort(UUID courseCohortId) {
    // Sin organización en el scope (evento de plataforma) se borra solo por cohorte.
    UUID organization = organizations.optionalOrganizationFilter().orElse(null);
    jdbc.update("delete from llm.notebook_labels where course_cohort_id = ?" + ORGANIZATION_IF_BOUND,
        courseCohortId, organization, organization);
    jdbc.update("delete from llm.notebook_tutor_profiles where course_cohort_id = ?" + ORGANIZATION_IF_BOUND,
        courseCohortId, organization, organization);
    jdbc.update("delete from llm.notebook_conversation_sources where course_cohort_id = ?" + ORGANIZATION_IF_BOUND,
        courseCohortId, organization, organization);
    jdbc.update("delete from llm.notebook_turns where course_cohort_id = ?" + ORGANIZATION_IF_BOUND,
        courseCohortId, organization, organization);
    // SDD 22: los planes de los resúmenes; los trabajos y archivos de PDF caen
    // con sus fuentes.
    jdbc.update("delete from llm.notebook_summary_plans where course_cohort_id = ?" + ORGANIZATION_IF_BOUND,
        courseCohortId, organization, organization);
    return jdbc.update("delete from llm.notebook_sources where course_cohort_id = ?" + ORGANIZATION_IF_BOUND,
        courseCohortId, organization, organization);
  }

  static NotebookSource map(ResultSet rs) throws SQLException {
    return new NotebookSource(rs.getObject("id", UUID.class),
        rs.getObject("course_cohort_id", UUID.class), rs.getObject("learner_id", UUID.class),
        NotebookSourceKind.valueOf(rs.getString("kind")), rs.getString("name"),
        rs.getString("source_url"), NotebookSourceState.valueOf(rs.getString("state")),
        rs.getString("failure_code"), rs.getObject("created_at", java.time.OffsetDateTime.class),
        rs.getBoolean("generated"));
  }
}
