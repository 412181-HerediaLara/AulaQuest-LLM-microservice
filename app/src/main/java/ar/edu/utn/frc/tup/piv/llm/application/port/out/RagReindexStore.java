package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Cola de reindexado de fragmentos RAG (LLM-EP09-H03, #3948): los que no
 * tienen vector o tienen el de otro modelo distinto del activo. El estado vive
 * en las propias filas, así que el reindexado es reanudable sin tabla aparte. */
public interface RagReindexStore {
  /** Toma con lock un lote de fragmentos de documentos activos a reindexar;
   * otra transacción concurrente nunca recibe los mismos ({@code SKIP LOCKED}).
   * Debe llamarse dentro de una transacción, que mantiene el lock hasta el
   * commit.
   * @param limit cantidad máxima de fragmentos
   * @return fragmentos tomados; vacía si no hay pendientes o no hay modelo activo */
  List<PendingChunk> claimBatch(int limit);

  /** Toma con lock un lote de fragmentos excluyendo las cohortes indicadas.
   * Útil para no reclamar fragmentos de cohortes sin IA en el ciclo de reindex.
   * Si {@code excludedCohorts} está vacío, delega en {@link #claimBatch(int)}.
   * Debe llamarse dentro de una transacción, que mantiene el lock hasta el commit.
   * @param limit cantidad máxima de fragmentos
   * @param excludedCohorts cohortes cuyos fragmentos no se reclaman
   * @return fragmentos tomados; vacía si no hay pendientes o no hay modelo activo */
  List<PendingChunk> claimBatch(int limit, Set<UUID> excludedCohorts);

  /** @param embedded vector y modelo nuevos de cada fragmento */
  void update(List<EmbeddedChunk> embedded);

  /** @param documentIds documentos a consultar
   * @return fragmentos pendientes de reindexar por documento (los que no
   *     figuran no tienen pendientes) */
  Map<UUID, Integer> pendingByDocument(Collection<UUID> documentIds);

  /** @param id fragmento
   * @param content texto a vectorizar
   * @param courseCohortId curso del documento: define el modelo (ADR-027) */
  record PendingChunk(UUID id, String content, UUID courseCohortId) {
    /** Sin curso: se vectoriza con el modelo global.
     * @param idParam fragmento
     * @param contentParam texto a vectorizar */
    public PendingChunk(UUID idParam, String contentParam) {
      this(idParam, contentParam, null);
    }
  }

  /** @param id fragmento
   * @param vector vector nuevo
   * @param embeddingModel modelo que lo generó, {@code "proveedor:modelo"} */
  record EmbeddedChunk(UUID id, float[] vector, String embeddingModel) { }
}
