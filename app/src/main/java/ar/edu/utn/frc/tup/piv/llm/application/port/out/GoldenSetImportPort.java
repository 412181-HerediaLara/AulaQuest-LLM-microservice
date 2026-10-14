package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.GoldenSetImportRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.ImportBatch;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.ImportRow;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Persists import batches and their validation state. */
public interface GoldenSetImportPort {
  /** @param request batch to create
   * @return created or existing batch */
  Optional<ImportBatch> create(GoldenSetImportRequest request);

  /** @param course owning course
   * @param batch import batch
   * @param row row number to replace
   * @param payload sanitized row content
   * @return whether the row was replaced */
  boolean replaceRow(UUID course, UUID batch, int row, JsonNode payload);

  /** @param course owning course
   * @param batch import batch
   * @return whether validation started */
  boolean beginValidation(UUID course, UUID batch);

  /** @param course owning course
   * @param batch import batch
   * @return rows in batch order */
  List<ImportRow> rows(UUID course, UUID batch);

  /** @param batch import batch
   * @param row row number
   * @param valid whether the row passed validation
   * @param errors validation errors */
  void rowResult(UUID batch, int row, boolean valid, String errors);

  /** @param batch import batch
   * @param valid whether every row passed validation */
  void finishValidation(UUID batch, boolean valid);

  /** @param course owning course
   * @param batch import batch
   * @return version claimed when the batch is ready */
  Optional<UUID> claimReady(UUID course, UUID batch);

  /** @param batch import batch
   * @param version target Golden Set version */
  void insertCases(UUID batch, UUID version);

  /** @param batch import batch to mark complete */
  void complete(UUID batch);
}
