package ar.edu.utn.frc.tup.piv.llm.application.service.copilot;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunTargetsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ChallengeSubcalibrationPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseRubricPackService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.Anchor;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.DimensionCustomInput;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotSession;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotInheritedRubric;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Lo que un desafío hereda del curso al calibrarse con el copiloto: la rúbrica
 * de la calibración activa del curso (la misma que lee B3 al entregar un
 * bundle sin {@code dimensions}) y si el curso tiene esa calibración. Solo
 * lee. Las dimensiones salen con la forma del bundle v2, con sus niveles.
 */
@Service
public class CopilotCourseRubric {

  /** Calibración activa del curso. */
  private final ChallengeSubcalibrationPort courseRuns;
  /** Rúbrica y golden set que fijó cada corrida. */
  private final CalibrationRunTargetsPort runs;
  /** Packs de rúbrica del curso. */
  private final CourseRubricPackService packs;

  /**
   * @param courseRunsParam calibración activa del curso
   * @param runsParam rúbrica que fijó cada corrida
   * @param packsParam packs de rúbrica del curso
   */
  public CopilotCourseRubric(ChallengeSubcalibrationPort courseRunsParam, CalibrationRunTargetsPort runsParam,
      CourseRubricPackService packsParam) {
    this.courseRuns = courseRunsParam;
    this.runs = runsParam;
    this.packs = packsParam;
  }

  /**
   * @param courseId curso
   * @return la rúbrica heredable del curso, o {@code unavailable} si no tiene
   * calibración activa
   */
  public CopilotInheritedRubric inheritable(UUID courseId) {
    return courseRuns.activeCourseRun(courseId)
        .flatMap(run -> runs.findTargets(courseId, run))
        .map(targets -> new CopilotInheritedRubric(dimensions(courseId, targets.rubricVersionId())))
        .orElseGet(CopilotInheritedRubric::unavailable);
  }

  /**
   * @param courseId curso
   * @return si el curso tiene una calibración activa de la que heredar
   */
  public boolean hasActiveCalibration(UUID courseId) {
    return courseRuns.activeCourseRun(courseId).flatMap(run -> runs.findTargets(courseId, run)).isPresent();
  }

  /**
   * @param session sesión del copiloto
   * @return estado del desafío que calibra la sesión; nulo si calibra el curso
   */
  public ChallengeStatus statusOf(CopilotSession session) {
    UUID challengeId = session.scopedChallengeId();
    return challengeId == null ? null
        : new ChallengeStatus(hasActiveCalibration(session.courseCohortId()),
            frozen(session.courseCohortId(), challengeId));
  }

  /**
   * Lo que la vista de una sesión de desafío necesita saber.
   *
   * @param courseCalibrationActive si el curso tiene calibración activa
   * @param frozen si la calibración del desafío está congelada
   */
  public record ChallengeStatus(boolean courseCalibrationActive, boolean frozen) {
  }

  /**
   * @param courseId curso
   * @param challengeId desafío
   * @return si la calibración del desafío está congelada (tuvo un intento
   * calificado y ya no cambia)
   */
  public boolean frozen(UUID courseId, UUID challengeId) {
    return courseRuns.isFrozen(courseId, challengeId);
  }

  private ArrayNode dimensions(UUID courseId, UUID rubricVersionId) {
    ArrayNode out = JsonNodeFactory.instance.arrayNode();
    for (DimensionCustomInput dimension : packs.get(courseId, rubricVersionId).dimensions()) {
      ObjectNode node = out.addObject();
      node.put("key", dimension.key());
      node.put("name", dimension.label());
      node.put("weight", dimension.weight());
      node.put("description", dimension.criterion());
      if (dimension.anchors() != null && !dimension.anchors().absent()) {
        ObjectNode levels = node.putObject("levels");
        level(levels, "low", dimension.anchors().low());
        level(levels, "medium", dimension.anchors().medium());
        level(levels, "high", dimension.anchors().high());
      }
    }
    return out;
  }

  private static void level(ObjectNode levels, String key, Anchor anchor) {
    if (anchor == null) {
      return;
    }
    ObjectNode node = levels.putObject(key);
    node.put("behavior", anchor.behavior());
    if (anchor.example() != null) {
      node.put("example", anchor.example());
    }
    if (anchor.referenceScore() != null) {
      node.put("reference_score", anchor.referenceScore());
    }
  }
}
