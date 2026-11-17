package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.time.Duration;

/** Cola de reindexado de fragmentos RAG (LLM-EP09-H03, #3948): los que no
 * tienen vector o tienen el de otro modelo distinto del activo. El estado vive
 * en las propias filas, así que el reindexado es reanudable sin tabla aparte. */
public interface RagReindexStore {
  /** Reclama un lote con token y vencimiento persistidos. La transacción corta
   * termina antes de invocar embeddings; otro worker solo lo reclama al vencer.
   * @param limit cantidad máxima de fragmentos
   * @return fragmentos tomados; vacía si no hay pendientes o no hay modelo activo */
  List<PendingChunk> claimBatch(int limit);

  /** Reclama un lote de fragmentos sin las cohortes excluidas (sin IA).
   * Con {@code excludedCohorts} vacío equivale a {@link #claimBatch(int)}.
   * @param limit cantidad máxima de fragmentos
   * @param excludedCohorts cohortes cuyos fragmentos no se reclaman
   * @return fragmentos tomados; vacía si no hay pendientes o no hay modelo activo */
  List<PendingChunk> claimBatch(int limit, Set<UUID> excludedCohorts);

  /** @param embedded vectores con su claim y contenido original
   * @return filas actualizadas con claim y origen aún vigentes */
  int update(List<EmbeddedChunk> embedded);

  /** @param chunks fragmentos reclamados
   * @param lease plazo suficiente para una invocación acotada
   * @return si todos siguen perteneciendo al worker */
  boolean renew(List<PendingChunk> chunks, Duration lease);

  /** Libera solamente los tokens propios, aun si el lote falló.
   * @param chunks fragmentos reclamados */
  void release(List<PendingChunk> chunks);

  /** @param documentIds documentos a consultar
   * @return fragmentos pendientes de reindexar por documento (los que no
   *     figuran no tienen pendientes) */
  Map<UUID, Integer> pendingByDocument(Collection<UUID> documentIds);

  /** @param id fragmento
   * @param content texto a vectorizar
   * @param courseCohortId curso del documento: define el modelo (ADR-027)
   * @param claimToken propietario durable
   * @param expectedModel modelo vigente al reclamar */
  record PendingChunk(UUID id, String content, UUID courseCohortId, UUID claimToken, String expectedModel) {
    /** Compatibilidad con fixtures sin persistencia.
     * @param idParam fragmento
     * @param contentParam contenido
     * @param courseParam cohorte */
    public PendingChunk(UUID idParam, String contentParam, UUID courseParam) {
      this(idParam, contentParam, courseParam, null, null);
    }
    /** Sin curso: se vectoriza con el modelo global.
     * @param idParam fragmento
     * @param contentParam texto a vectorizar */
    public PendingChunk(UUID idParam, String contentParam) {
      this(idParam, contentParam, null);
    }
  }

  /** Tamaño del índice de un curso, para estimar su reindexado.
   * @param courseCohortId curso
   * @return fragmentos de sus documentos activos y el modelo vigente */
  default IndexSize indexSize(UUID courseCohortId) {
    throw new UnsupportedOperationException("Este store no estima el tamaño del índice");
  }

  /** @param chunks fragmentos de texto de los documentos activos del curso
   * @param currentModel modelo vigente, o {@code null} si el curso no tiene */
  record IndexSize(long chunks, String currentModel) { }

  /** @param id fragmento
   * @param vector vector nuevo
   * @param embeddingModel modelo que lo generó, {@code "proveedor:modelo"}
   * @param claim snapshot que autoriza el cierre */
  record EmbeddedChunk(UUID id, float[] vector, String embeddingModel, PendingChunk claim) { }
}
