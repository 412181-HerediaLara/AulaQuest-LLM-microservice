package ar.edu.utn.frc.tup.piv.llm.application.calibration;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftRunPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftRunPort.Candidate;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftRunPort.DeploymentTarget;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Models a teacher may pick to calibrate a course, and the one used by default. */
@Service
public class CalibrationModelChoicesService {
  /** Candidate and course evaluator access. */
  private final CalibrationDraftRunPort runs;

  /** @param runsParam run operations */
  public CalibrationModelChoicesService(CalibrationDraftRunPort runsParam) {
    this.runs = runsParam;
  }

  /** @param courseId course scope
   * @return the live candidates and the default: the course evaluator, then
   *     the global calibration target, then none */
  public Choices choices(UUID courseId) {
    UUID preferred = runs.courseEvaluator(courseId).or(runs::calibrationTarget)
        .map(DeploymentTarget::id).orElse(null);
    return new Choices(preferred, runs.candidates());
  }

  /** @param defaultDeploymentId model used when the teacher picks none, or null
   * @param items live candidates, in slot order */
  public record Choices(UUID defaultDeploymentId, List<Candidate> items) { }
}
