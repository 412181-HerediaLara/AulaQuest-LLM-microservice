package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookSelectionPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSourceSelection;
import java.sql.Array;
import java.sql.SQLException;
import java.sql.Types;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Selección de fuentes de cada conversación del cuaderno en PostgreSQL
 * (V281). Toda consulta filtra por organización, curso y alumno; la fila con
 * {@code conversation_id} nulo es la de la conversación por defecto. */
@Repository
public class JdbcNotebookSelections implements NotebookSelectionPort {
  /** Filtro del dueño: organización, curso y alumno. */
  private static final String OWNER = " where organization_id = ? and course_cohort_id = ?"
      + " and learner_id = ?";
  /** Alta o reemplazo; el índice que choca depende de si hay conversación. */
  private static final String INSERT = "insert into llm.notebook_conversation_sources (organization_id,"
      + " course_cohort_id, learner_id, conversation_id, document_ids, own_source_ids)"
      + " values (?, ?, ?, ?, ?, ?)";
  /** Reemplazo de lo que ya estaba guardado. */
  private static final String REPLACE = " do update set document_ids = excluded.document_ids,"
      + " own_source_ids = excluded.own_source_ids, updated_at = now()";
  /** Choque con la selección de la conversación por defecto. */
  private static final String ON_DEFAULT = " on conflict (organization_id, course_cohort_id, learner_id)"
      + " where conversation_id is null";
  /** Choque con la selección de la conversación. */
  private static final String ON_CONVERSATION = " on conflict (conversation_id)"
      + " where conversation_id is not null";
  /** Tipo de los elementos de los arreglos. */
  private static final String UUID_TYPE = "uuid";
  /** Posición del parámetro de la cohorte. */
  private static final int COURSE_COHORT_PARAM = 2;
  /** Posición del parámetro del alumno. */
  private static final int LEARNER_PARAM = 3;
  /** Posición del parámetro de la conversación. */
  private static final int CONVERSATION_PARAM = 4;
  /** Posición del parámetro de los documentos del curso. */
  private static final int DOCUMENTS_PARAM = 5;
  /** Posición del parámetro de las fuentes propias. */
  private static final int OWN_SOURCES_PARAM = 6;

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;
  /** Organización del pedido. */
  private final OrganizationScopeContext organizations;

  /** @param jdbcParam plantilla JDBC del datasource propio
   * @param organizationsParam organización del pedido */
  public JdbcNotebookSelections(JdbcTemplate jdbcParam, OrganizationScopeContext organizationsParam) {
    this.jdbc = jdbcParam;
    this.organizations = organizationsParam;
  }

  /** {@inheritDoc} */
  @Override
  public Optional<NotebookSourceSelection> find(UUID courseCohortId, UUID learnerId, UUID conversationId) {
    return jdbc.query("select document_ids, own_source_ids from llm.notebook_conversation_sources" + OWNER
        + " and conversation_id is not distinct from ?", (rs, n) -> new NotebookSourceSelection(
            ids(rs.getArray("document_ids")), ids(rs.getArray("own_source_ids"))),
        organizations.organizationFilter(), courseCohortId, learnerId, conversationId).stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public void save(UUID courseCohortId, UUID learnerId, UUID conversationId, NotebookSourceSelection selection) {
    UUID organization = organizations.organizationForWrite();
    jdbc.update(INSERT + (conversationId == null ? ON_DEFAULT : ON_CONVERSATION) + REPLACE, ps -> {
      ps.setObject(1, organization);
      ps.setObject(COURSE_COHORT_PARAM, courseCohortId);
      ps.setObject(LEARNER_PARAM, learnerId);
      ps.setObject(CONVERSATION_PARAM, conversationId);
      if (selection.documentIds() == null) {
        ps.setNull(DOCUMENTS_PARAM, Types.ARRAY);
      } else {
        ps.setArray(DOCUMENTS_PARAM, ps.getConnection().createArrayOf(UUID_TYPE, selection.documentIds().toArray()));
      }
      ps.setArray(OWN_SOURCES_PARAM, ps.getConnection().createArrayOf(UUID_TYPE, selection.ownSourceIds().toArray()));
    });
  }

  // Un arreglo nulo es «todo el material»; vacío es «ninguno».
  private static List<UUID> ids(Array array) throws SQLException {
    return array == null ? null : Arrays.asList((UUID[]) array.getArray());
  }
}
