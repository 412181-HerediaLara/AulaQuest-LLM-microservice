package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagBenchmarkCase;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagBenchmarkRun;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Persists benchmark cases and run results. */
public interface RagBenchmarkPort {
  /** @param item case to persist
   * @return persisted case
   */
  RagBenchmarkCase saveCase(RagBenchmarkCase item);

  /** @param courseCohortId owning cohort
   * @return active cases
   */
  List<RagBenchmarkCase> findActiveCases(UUID courseCohortId);

  /** @param run completed benchmark run */
  void saveRun(RagBenchmarkRun run);

  /** @param id run identifier
   * @return matching run when present
   */
  Optional<RagBenchmarkRun> findRunById(UUID id);
}
