package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.Collection;
import java.util.UUID;

/** Reads Golden Set case counts and human reference completeness. */
public interface GoldenSetReferencePort {
  /** @param goldenSetVersionId Golden Set version
   * @return number of persisted cases */
  int countCases(UUID goldenSetVersionId);

  /** @param goldenSetVersionId Golden Set version
   * @param dimensionKeys required rubric keys
   * @return whether every case has a valid reference score */
  boolean hasCompleteReferenceScores(UUID goldenSetVersionId, Collection<String> dimensionKeys);
}
