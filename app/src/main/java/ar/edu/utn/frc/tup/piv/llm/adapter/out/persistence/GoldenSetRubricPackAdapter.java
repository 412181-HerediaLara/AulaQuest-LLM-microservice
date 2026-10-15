package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.GoldenSetRubricPackPort;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.CourseGoldenSetVersion;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Adapts Golden Set pack operations to persistence. */
@Component
public final class GoldenSetRubricPackAdapter implements GoldenSetRubricPackPort {
  /** Golden Set persistence. */
  private final CourseGoldenSetRepository goldenSets;

  /** Creates the Golden Set adapter.
   * @param goldenSetsParam Golden Set persistence
   */
  public GoldenSetRubricPackAdapter(CourseGoldenSetRepository goldenSetsParam) {
    this.goldenSets = goldenSetsParam;
  }

  @Override
  public Optional<GoldenSet> find(UUID courseId, UUID versionId) {
    return goldenSets.find(courseId, versionId)
        .map(set -> new GoldenSet(set.id(), set.state()));
  }

  @Override
  public boolean hasCompleteReferenceScores(UUID versionId, List<String> dimensionKeys) {
    return goldenSets.hasCompleteReferenceScores(versionId, dimensionKeys);
  }

  @Override
  public Optional<CourseGoldenSetVersion> createNextDraft(UUID courseId, UUID publishedVersionId,
      UUID actorId, UUID rubricVersionId, List<String> dimensionKeys) {
    return goldenSets.createNextDraftPreparedForRubric(courseId, publishedVersionId, actorId,
        rubricVersionId, dimensionKeys);
  }
}
