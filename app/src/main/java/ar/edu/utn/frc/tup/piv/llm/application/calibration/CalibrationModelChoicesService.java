package ar.edu.utn.frc.tup.piv.llm.application.calibration;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftRunPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftRunPort.Candidate;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftRunPort.DeploymentTarget;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
   * @return the default (the course evaluator, then the evaluator in use, then
   *     the calibration target, then none) and the models to pick, without
   *     repeats and in order: the course evaluator, the evaluator in use, the
   *     candidates */
  public Choices choices(UUID courseId) {
    return choices(courseId, null);
  }

  /** @param courseId course scope
   * @param teacher teacher who asks, or {@code null}; her personal keys' models
   *     are offered last, to calibrate paid by her own key
   * @return the same as {@link #choices(UUID)} plus the teacher's own key models */
  public Choices choices(UUID courseId, UUID teacher) {
    UUID preferred = CalibrationModelDefault.of(runs, courseId)
        .map(DeploymentTarget::id).orElse(null);
    List<Candidate> candidates = runs.candidates();
    Map<UUID, Model> items = new LinkedHashMap<>();
    runs.courseEvaluator(courseId)
        .ifPresent(target -> add(items, target.id(), Source.COURSE_ASSIGNED, candidates));
    runs.activeEvaluator(courseId)
        .ifPresent(target -> add(items, target.id(), Source.PLATFORM_ACTIVE, candidates));
    candidates.forEach(candidate -> items.putIfAbsent(candidate.id(), Model.from(candidate, Source.CANDIDATE)));
    if (teacher != null) {
      runs.personalKeyModels(teacher)
          .forEach(personal -> items.putIfAbsent(personal.id(), Model.from(personal, Source.PERSONAL_KEY)));
    }
    return new Choices(preferred, List.copyOf(items.values()));
  }

  /** @return los candidatos de la plataforma, sin importar el curso */
  public List<UUID> platformCandidateIds() {
    return runs.candidates().stream().map(Candidate::id).toList();
  }

  // El modelo del curso puede no ser candidato: se lee por id.
  private void add(Map<UUID, Model> items, UUID id, Source source, List<Candidate> candidates) {
    if (items.containsKey(id)) {
      return;
    }
    candidates.stream().filter(candidate -> id.equals(candidate.id())).findFirst()
        .or(() -> runs.deployment(id))
        .ifPresent(found -> items.put(id, Model.from(found, source)));
  }

  /** Where a listed model comes from, by priority. */
  public enum Source {
    /** Model assigned to the course as evaluator, active or pending. */
    COURSE_ASSIGNED,
    /** Evaluator in use on the platform. */
    PLATFORM_ACTIVE,
    /** Live candidate. */
    CANDIDATE,
    /** Model of one of the asking teacher's personal keys (she pays the run). */
    PERSONAL_KEY
  }

  /** @param defaultDeploymentId model used when the teacher picks none, or null
   * @param items models to pick, in priority order */
  public record Choices(UUID defaultDeploymentId, List<Model> items) {

    /** @param deploymentId model to look for
     * @return whether the teacher may pick it */
    public boolean offers(UUID deploymentId) {
      return items.stream().anyMatch(model -> model.id().equals(deploymentId));
    }
  }

  /** @param id deployment identifier of a model a teacher may pick
   * @param providerKey provider key
   * @param credentialName visible credential name
   * @param modelId model identifier at the provider
   * @param candidateSlot candidate slot, or null if it is not a candidate
   * @param source why it is offered */
  public record Model(UUID id, String providerKey, String credentialName, String modelId, Integer candidateSlot,
      Source source) {

    static Model from(Candidate candidate, Source source) {
      return new Model(candidate.id(), candidate.providerKey(), candidate.credentialName(), candidate.modelId(),
          candidate.candidateSlot(), source);
    }
  }
}
