package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookLabelPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookLabel;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Adaptador JDBC para etiquetas de fuentes del cuaderno en PostgreSQL (V266). */
@Repository
public class JdbcNotebookLabels implements NotebookLabelPort {

  /** Columnas que se devuelven de una etiqueta. */
  private static final String COLUMNS = "id, course_cohort_id, learner_id, name, color, created_at";
  /** Filtro obligatorio de dueño de la etiqueta. */
  private static final String OWNER = " where organization_id = ? and course_cohort_id = ? and learner_id = ?";

  /** Plantilla JDBC del módulo. */
  private final JdbcTemplate jdbc;
  /** Organización activa, que acota cada consulta. */
  private final OrganizationScopeContext organizations;

  /** @param jdbcParam plantilla JDBC
   * @param organizationsParam contexto de organización */
  public JdbcNotebookLabels(JdbcTemplate jdbcParam, OrganizationScopeContext organizationsParam) {
    this.jdbc = jdbcParam;
    this.organizations = organizationsParam;
  }

  /** {@inheritDoc} */
  @Override
  public List<NotebookLabel> list(UUID courseCohortId, UUID learnerId) {
    return jdbc.query("select " + COLUMNS + " from llm.notebook_labels" + OWNER
        + " order by lower(name), id", (rs, n) -> map(rs),
        organizations.organizationFilter(), courseCohortId, learnerId);
  }

  /** {@inheritDoc} */
  @Override
  public Optional<NotebookLabel> find(UUID id, UUID courseCohortId, UUID learnerId) {
    return jdbc.query("select " + COLUMNS + " from llm.notebook_labels" + OWNER + " and id = ?",
        (rs, n) -> map(rs), organizations.organizationFilter(), courseCohortId, learnerId, id)
        .stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public Optional<NotebookLabel> findByName(UUID courseCohortId, UUID learnerId, String name) {
    return jdbc.query("select " + COLUMNS + " from llm.notebook_labels" + OWNER
        + " and lower(name) = lower(?)", (rs, n) -> map(rs),
        organizations.organizationFilter(), courseCohortId, learnerId, name)
        .stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public NotebookLabel insert(UUID courseCohortId, UUID learnerId, String name, String color) {
    return jdbc.queryForObject("insert into llm.notebook_labels (organization_id, course_cohort_id,"
        + " learner_id, name, color) values (?, ?, ?, ?, ?) returning " + COLUMNS,
        (rs, n) -> map(rs), organizations.organizationForWrite(), courseCohortId, learnerId,
        name, color);
  }

  /** {@inheritDoc} */
  @Override
  public Optional<NotebookLabel> update(UUID id, UUID courseCohortId, UUID learnerId, String name,
      String color) {
    return jdbc.query("update llm.notebook_labels set"
        + " name = coalesce(?, name),"
        + " color = coalesce(?, color)"
        + OWNER + " and id = ? returning " + COLUMNS,
        (rs, n) -> map(rs), name, color,
        organizations.organizationFilter(), courseCohortId, learnerId, id)
        .stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public boolean delete(UUID id, UUID courseCohortId, UUID learnerId) {
    return jdbc.update("delete from llm.notebook_labels" + OWNER + " and id = ?",
        organizations.organizationFilter(), courseCohortId, learnerId, id) > 0;
  }

  /** {@inheritDoc} */
  @Override
  public Map<UUID, List<String>> labelNamesBySources(UUID courseCohortId, UUID learnerId,
      List<UUID> sourceIds) {
    if (sourceIds == null || sourceIds.isEmpty()) {
      return Map.of();
    }
    String placeholders = String.join(",", Collections.nCopies(sourceIds.size(), "?"));
    var args = new ArrayList<Object>();
    args.add(organizations.organizationFilter());
    args.add(courseCohortId);
    args.add(learnerId);
    args.addAll(sourceIds);

    Map<UUID, List<String>> result = sourceIds.stream().collect(java.util.stream.Collectors.toMap(
        sourceId -> sourceId, sourceId -> new ArrayList<>(), (first, second) -> first,
        LinkedHashMap::new));
    jdbc.query("select sl.source_id, l.name from llm.notebook_source_labels sl"
        + " join llm.notebook_labels l on l.id = sl.label_id"
        + " where l.organization_id = ? and l.course_cohort_id = ? and l.learner_id = ?"
        + " and sl.source_id in (" + placeholders + ") order by lower(l.name)",
        (rs) -> {
          UUID sourceId = rs.getObject("source_id", UUID.class);
          String name = rs.getString("name");
          List<String> list = result.get(sourceId);
          if (list != null) {
            list.add(name);
          }
        }, args.toArray());
    return result;
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public boolean assign(UUID sourceId, UUID courseCohortId, UUID learnerId, List<UUID> labelIds) {
    Integer found = jdbc.queryForObject("select count(*) from llm.notebook_sources"
        + OWNER + " and id = ?", Integer.class,
        organizations.organizationFilter(), courseCohortId, learnerId, sourceId);
    if (found == null || found == 0) {
      return false;
    }
    jdbc.update("delete from llm.notebook_source_labels where source_id = ?", sourceId);
    if (labelIds != null && !labelIds.isEmpty()) {
      String placeholders = String.join(",", Collections.nCopies(labelIds.size(), "?"));
      var args = new ArrayList<Object>();
      args.add(sourceId);
      args.add(organizations.organizationFilter());
      args.add(courseCohortId);
      args.add(learnerId);
      args.addAll(labelIds);
      jdbc.update("insert into llm.notebook_source_labels (source_id, label_id)"
          + " select ?, id from llm.notebook_labels"
          + OWNER + " and id in (" + placeholders + ")", args.toArray());
    }
    return true;
  }

  private static NotebookLabel map(ResultSet rs) throws SQLException {
    return new NotebookLabel(
        rs.getObject("id", UUID.class),
        rs.getObject("course_cohort_id", UUID.class),
        rs.getObject("learner_id", UUID.class),
        rs.getString("name"),
        rs.getString("color"),
        rs.getObject("created_at", OffsetDateTime.class));
  }
}
