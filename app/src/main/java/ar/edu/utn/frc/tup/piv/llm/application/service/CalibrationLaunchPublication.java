package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.calibration.VerificationCaseMaterializer;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationLaunchPort;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Publica en el lanzamiento lo que el borrador todavía tiene en borrador.
 * El golden set va primero, porque la rúbrica exige un golden set publicado.
 * Ninguna de las dos publicaciones expira la calibración vigente. */
@Service
public class CalibrationLaunchPublication implements CalibrationLaunchPort {
  /** Estado de una versión en borrador. */
  private static final String DRAFT = "DRAFT";
  /** Packs de rúbrica del curso. */
  private final CourseRubricPackService packs;
  /** Golden sets del curso. */
  private final CourseGoldenSetService goldenSets;
  /** Suma los casos que el docente resolvió; nulo sin memoria. */
  private VerificationCaseMaterializer verification;

  /**
   * @param packsParam packs de rúbrica del curso
   * @param goldenSetsParam golden sets del curso
   */
  public CalibrationLaunchPublication(CourseRubricPackService packsParam, CourseGoldenSetService goldenSetsParam) {
    this.packs = packsParam;
    this.goldenSets = goldenSetsParam;
  }

  /** @param verificationParam suma los casos resueltos por el docente al golden set */
  @Autowired(required = false)
  void setVerification(VerificationCaseMaterializer verificationParam) {
    this.verification = verificationParam;
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public void publishDraftVersions(UUID courseId, UUID rubricVersionId, UUID goldenSetVersionId,
      CallerIdentity actor) {
    if (DRAFT.equals(goldenSets.get(courseId, goldenSetVersionId).state())) {
      // Los casos resueltos por el docente entran antes de publicar: después el golden set es inmutable.
      if (verification != null) {
        verification.addResolvedCases(courseId, rubricVersionId, goldenSetVersionId);
      }
      goldenSets.publishForCalibration(courseId, goldenSetVersionId, actor);
    }
    if (DRAFT.equals(packs.get(courseId, rubricVersionId).state())) {
      packs.publish(courseId, rubricVersionId, goldenSetVersionId, actor);
    }
  }
}
