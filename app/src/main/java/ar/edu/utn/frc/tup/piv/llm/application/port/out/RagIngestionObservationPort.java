package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagJobState;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/** Observes terminal RAG ingestion results without mutating job state. */
public interface RagIngestionObservationPort {
  /** @param windowStart start of the observation window
   * @param terminalBefore grace limit before declaring a result missing
   * @return aggregate totals and the jobs missing a result in the outbox */
  ResultObservation observeMaterialResults(
      OffsetDateTime windowStart, OffsetDateTime terminalBefore);

  /** Cuenta los trabajos por estado accionable de la cola (auditoría EP-09, T02).
   * @return cantidad de trabajos en {@code QUEUED}, {@code RUNNING} y
   *     {@code FAILED}; los estados ausentes se omiten */
  Map<RagJobState, Long> countJobsByState();

  /** Aggregate data and per-job evidence used by the ingestion monitor.
   * @param results observed terminal jobs
   * @param failures observed terminal failed jobs
   * @param missing terminal jobs without a persisted result */
  record ResultObservation(long results, long failures, List<RagIngestionJob> missing) { }
}
