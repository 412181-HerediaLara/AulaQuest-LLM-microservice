package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseRubricPackPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.DimensionCustomInput;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Adapts course rubric pack operations to the persistence repository. */
@Component
public final class CourseRubricPackAdapter implements CourseRubricPackPort {
  /** Rubric pack persistence. */
  private final RubricVersionRepository rubrics;

  /** Creates the pack adapter.
   * @param rubricsParam rubric persistence
   */
  public CourseRubricPackAdapter(RubricVersionRepository rubricsParam) {
    this.rubrics = rubricsParam;
  }

  @Override
  public List<PackVersion> list(UUID courseId) {
    return rubrics.listCoursePacks(courseId).stream().map(CourseRubricPackAdapter::toModel).toList();
  }

  @Override
  public boolean nameTaken(UUID courseId, String name) {
    return rubrics.courseFamilyNameTaken(courseId, name);
  }

  @Override
  public boolean ownByChallenge(UUID courseId, UUID versionId, UUID challengeId) {
    return rubrics.ownCoursePackByChallenge(courseId, versionId, challengeId);
  }

  @Override
  public Optional<PackVersion> find(UUID courseId, UUID versionId) {
    return rubrics.findCoursePack(courseId, versionId).map(CourseRubricPackAdapter::toModel);
  }

  @Override
  public PackVersion create(UUID courseId, String name, List<DimensionCustomInput> dimensions, UUID actorId) {
    return toModel(rubrics.createCoursePack(courseId, name, dimensions, actorId));
  }

  @Override
  public boolean update(UUID courseId, UUID versionId, long revision, String name,
      List<DimensionCustomInput> dimensions) {
    return rubrics.updateCoursePack(courseId, versionId, revision, name, dimensions);
  }

  @Override
  public boolean publish(UUID courseId, UUID versionId) {
    return rubrics.publishCoursePack(courseId, versionId);
  }

  @Override
  public Optional<PackVersion> createNext(UUID courseId, UUID versionId, UUID actorId) {
    return rubrics.createNextCoursePack(courseId, versionId, actorId)
        .map(CourseRubricPackAdapter::toModel);
  }

  @Override
  public boolean retire(UUID courseId, UUID versionId, UUID actorId) {
    return rubrics.retireCoursePack(courseId, versionId, actorId);
  }

  private static PackVersion toModel(RubricVersionRepository.CoursePackVersion version) {
    return new PackVersion(version.id(), version.familyId(), version.version(), version.name(),
        version.state(), version.revision(), version.dimensions());
  }
}
