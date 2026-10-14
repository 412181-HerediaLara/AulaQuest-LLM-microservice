package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Persistence boundary for private calibration drafts. */
@SuppressWarnings("PMD.CommentSize")
public interface CalibrationDraftPort {
  /** @param draftId draft identifier
   * @return draft if it exists
   */
  Optional<CalibrationDraft> findById(UUID draftId);

  /** Lists drafts for a read-only administrative metadata view.
   * @param offset zero-based result offset
   * @param limit bounded page size
   * @return drafts ordered newest first
   */
  List<CalibrationDraft> findPage(int offset, int limit);

  /** @return total draft count for administrative pagination */
  long countAll();

  /** @param draftId draft identifier
   * @param expectedRevision expected optimistic-lock revision
   * @return whether the stored draft has that revision
   */
  boolean hasRevision(UUID draftId, long expectedRevision);

  /** @param draftId draft identifier
   * @return selected resources and skills in their persisted order
   */
  Optional<ResourceSelection> findResourceSelection(UUID draftId);

  /** Creates a private draft and its initial partial selection atomically.
   * @param draft new draft identity and baseline
   * @param selection initial optional selection
   * @return persisted draft
   */
  CalibrationDraft create(CalibrationDraft draft, ResourceSelection selection);

  /** Replaces selections and baseline using an optimistic revision check.
   * @param draftId draft identifier
   * @param expectedRevision editor revision
   * @param baseline safe baseline JSON
   * @param selection replacement selection, including an empty selection
   * @return updated draft with incremented revision
   */
  CalibrationDraft update(UUID draftId, long expectedRevision, String baseline, ResourceSelection selection);

  /** Consumes a draft after a run is accepted.
   * @param draftId draft identifier
   * @param expectedRevision submitted revision
   * @return consumed draft
   */
  CalibrationDraft consume(UUID draftId, long expectedRevision);

  /** Abandons an editable draft.
   * @param draftId draft identifier
   * @param expectedRevision submitted revision
   * @return abandoned draft
   */
  CalibrationDraft abandon(UUID draftId, long expectedRevision);

  /**
   * @param id run identifier
   * @param state lifecycle state
   * @param stage current stage
   * @param rubricVersionId rubric version
   * @param goldenSetVersionId Golden Set version
   * @param progress run progress
   * @param maeFinal final MAE
   * @param maxIndividualError maximum error
   * @param failureCode stable failure code
   * @param createdAt creation time
   * @param finishedAt completion time
   */
  record CalibrationRunSummary(
      UUID id, String state, String stage, UUID rubricVersionId, UUID goldenSetVersionId,
      int progress, java.math.BigDecimal maeFinal, Integer maxIndividualError, String failureCode,
      java.time.Instant createdAt, java.time.Instant finishedAt) { }

  /** Draft resource references.
   * @param rubricVersionId selected rubric
   * @param goldenSetVersionId selected Golden Set
   * @param challengeId selected challenge
   * @param skillVersionIds selected skills
   */
  record ResourceSelection(
      UUID rubricVersionId,
      UUID goldenSetVersionId,
      UUID challengeId,
      List<UUID> skillVersionIds) {
    /** Copies skill ids to an immutable list. */
    public ResourceSelection {
      skillVersionIds = copyOrEmpty(skillVersionIds);
    }

    private static List<UUID> copyOrEmpty(List<UUID> list) {
      return list == null ? List.of() : List.copyOf(list);
    }
  }
}
