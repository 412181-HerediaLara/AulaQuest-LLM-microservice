package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.PresetDetail;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.PresetSummary;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Reads visible evaluation presets from the catalog. */
public interface EvaluationPresetCatalogPort {
  /** @param userId requesting user
   * @param courseIds authorized course scopes
   * @param query optional title or description filter
   * @return number of matching presets
   */
  int countAvailable(UUID userId, List<UUID> courseIds, String query);

  /** @param userId requesting user
   * @param courseIds authorized course scopes
   * @param query optional title or description filter
   * @param page zero-based page number
   * @param size page size
   * @return matching preset summaries
   */
  List<PresetSummary> findAvailable(
      UUID userId, List<UUID> courseIds, String query, int page, int size);

  /** @param id preset identifier
   * @param userId requesting user
   * @param courseIds authorized course scopes
   * @return preset when visible to the caller
   */
  Optional<PresetDetail> findByIdAndVisible(UUID id, UUID userId, List<UUID> courseIds);
}
