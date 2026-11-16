package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationLaunchPort;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Publica en el lanzamiento lo que el borrador todavía tiene en borrador. El golden set va primero, porque la
 * rúbrica exige un golden set publicado para publicarse. Ninguna de las dos publicaciones expira la calibración
 * vigente del curso. */
@Service
public class CalibrationLaunchPublication implements CalibrationLaunchPort {
  /** Estado de una versión en borrador. */
  private static final String DRAFT = "DRAFT";
  /** Packs de rúbrica del curso. */
  private final CourseRubricPackService packs;
  /** Golden sets del curso. */
  private final CourseGoldenSetService goldenSets;

  /**
   * @param packsParam packs de rúbrica del curso
   * @param goldenSetsParam golden sets del curso
   */
  public CalibrationLaunchPublication(CourseRubricPackService packsParam, CourseGoldenSetService goldenSetsParam) {
    this.packs = packsParam;
    this.goldenSets = goldenSetsParam;
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public void publishDraftVersions(UUID courseId, UUID rubricVersionId, UUID goldenSetVersionId,
      CallerIdentity actor) {
    if (DRAFT.equals(goldenSets.get(courseId, goldenSetVersionId).state())) {
      goldenSets.publishForCalibration(courseId, goldenSetVersionId, actor);
    }
    if (DRAFT.equals(packs.get(courseId, rubricVersionId).state())) {
      packs.publish(courseId, rubricVersionId, goldenSetVersionId, actor);
    }
  }
}
