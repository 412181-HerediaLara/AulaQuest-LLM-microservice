package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Diagnóstico del RAG (T6): una búsqueda sin resultados puede deberse a que los
 * fragmentos estén vectorizados con otro modelo (el filtro por
 * {@code ACTIVE_EMBEDDING_MODEL} es silencioso) y no a que falte material. No
 * cambia el resultado de la búsqueda: solo avisa para que operaciones revise el
 * reindexado. */
@Component
public class RagEmbeddingDiagnostics {
  /** Diagnóstico de una búsqueda vacía. */
  private static final Logger LOG = LoggerFactory.getLogger(RagEmbeddingDiagnostics.class);

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam plantilla JDBC del datasource propio del servicio. */
  public RagEmbeddingDiagnostics(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** Si no hay fragmentos con el vector del modelo activo, pero sí de otro
   * modelo, deja un aviso: es el caso típico de un reindexado pendiente.
   * @param courseCohortId cohorte consultada
   * @param documentIds documentos pedidos en la búsqueda */
  public void warnIfNoActiveVectors(UUID courseCohortId, List<UUID> documentIds) {
    try {
      String inSql = String.join(",", Collections.nCopies(documentIds.size(), "?"));
      List<Object> params = new ArrayList<>();
      params.add(courseCohortId);
      params.addAll(documentIds);
      Integer pending =
          jdbc.queryForObject(
              "select count(*) from llm.rag_chunks c join llm.rag_documents d"
                  + " on d.id = c.document_id and d.course_cohort_id = ?"
                  + " where c.document_id in (" + inSql + ") and c.embedding is not null"
                  + " and (" + PgVectorStoreAdapter.ACTIVE_EMBEDDING_MODEL + " is null"
                  + " or c.embedding_model is distinct from "
                  + PgVectorStoreAdapter.ACTIVE_EMBEDDING_MODEL + ")",
              Integer.class,
              params.toArray());
      if (pending != null && pending > 0) {
        LOG.warn(
            "Busqueda RAG sin resultados: {} fragmentos vectorizados con otro modelo;"
                + " revisar el reindexado [courseCohortId={}]",
            pending,
            courseCohortId);
      }
    } catch (RuntimeException diagnosticFailure) {
      LOG.debug("No se pudo diagnosticar el modelo de embeddings del RAG", diagnosticFailure);
    }
  }
}
