package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialVersion;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialVersionState;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagJobState;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagMaterialVersionQueryPort;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Lectura de las versiones de un material (#3980): las indexadas salen de
 * {@code rag_documents} y las que siguen en ingesta, de sus trabajos sin
 * documento. El estado se deriva con {@link MaterialVersionState}. */
@Repository
public class RagMaterialVersionRepository implements RagMaterialVersionQueryPort {
  /** Versiones indexadas más las que todavía no tienen documento. */
  private static final String VERSIONS =
      "select d.id as document_id, d.version, null as job_state, d.active,"
          + " d.retired_at, d.content_hash, d.uploaded_at as created_at"
          + " from llm.rag_documents d where d.course_cohort_id = ? and d.content_id = ?"
          + " union all"
          + " select null, j.version, j.state, false, null, null, j.created_at"
          + " from llm.rag_ingestion_jobs j where j.course_cohort_id = ? and j.content_id = ?"
          + " and j.document_id is null"
          + " order by version desc, created_at desc";

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam plantilla JDBC del datasource propio del servicio */
  public RagMaterialVersionRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** @param courseCohortId cohorte propietaria
   * @param contentId identidad del material en Tema 02
   * @return las versiones del material, de la más nueva a la más vieja */
  @Override
  public List<MaterialVersion> findVersions(UUID courseCohortId, String contentId) {
    return jdbc.query(
        VERSIONS,
        (rs, row) -> {
          UUID documentId = rs.getObject("document_id", UUID.class);
          OffsetDateTime retiredAt = rs.getObject("retired_at", OffsetDateTime.class);
          MaterialVersionState state =
              documentId == null
                  ? MaterialVersionState.ofPendingJob(RagJobState.valueOf(rs.getString("job_state")))
                  : MaterialVersionState.ofIndexed(rs.getBoolean("active"), retiredAt != null);
          return new MaterialVersion(
              documentId,
              rs.getInt("version"),
              state,
              rs.getString("content_hash"),
              rs.getObject("created_at", OffsetDateTime.class),
              retiredAt);
        },
        courseCohortId,
        contentId,
        courseCohortId,
        contentId);
  }
}
