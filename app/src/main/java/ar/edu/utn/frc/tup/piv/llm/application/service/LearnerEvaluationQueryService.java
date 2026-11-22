package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.LearnerEvaluation;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationCorrectionPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationDoubtPort;
import ar.edu.utn.frc.tup.piv.llm.application.model.PublishedEvaluationOwner;
import ar.edu.utn.frc.tup.piv.llm.application.model.PublishedLearnerEvaluation;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PublishedEvaluationQueryPort;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Consulta de la nota de un intento por parte de su alumno (US #4423, CA4 y
 * CA5). Un intento ajeno se trata igual que uno inexistente. */
@Service
public class LearnerEvaluationQueryService {
  /** Evaluaciones publicadas, append-only. */
  private final PublishedEvaluationQueryPort published;
  /** Lee la transcripción guardada como JSON. */
  private final ObjectMapper mapper;
  /** Correcciones docentes, que definen la nota vigente. */
  private final EvaluationCorrectionPort corrections;

  /** Dudas de la IA: una nota retenida no se muestra. */
  private final EvaluationDoubtPort doubts;

  /** @param publishedParam evaluaciones publicadas
   * @param mapperParam mapper Jackson para la transcripción
   * @param correctionsParam correcciones docentes
   * @param doubtsParam dudas de la IA sobre las notas */
  public LearnerEvaluationQueryService(
      PublishedEvaluationQueryPort publishedParam,
      ObjectMapper mapperParam,
      EvaluationCorrectionPort correctionsParam,
      EvaluationDoubtPort doubtsParam) {
    this.published = publishedParam;
    this.mapper = mapperParam;
    this.corrections = correctionsParam;
    this.doubts = doubtsParam;
  }

  /** @param attemptId intento consultado
   * @param learnerId alumno que consulta
   * @return la nota, o vacío si no existe o es de otro alumno; retenida,
   *     solo {@code UNDER_REVIEW}, sin nota ni desglose */
  public Optional<LearnerEvaluation> findForLearner(UUID attemptId, UUID learnerId) {
    return published
        .findForLearner(attemptId)
        .filter(row -> row.learnerId().equals(learnerId))
        .map(row -> doubts.isUnderReview(row.attemptId())
            ? LearnerEvaluation.underReview(row.attemptId(), row.courseCohortId())
            : toView(row));
  }

  /** @param attemptId intento sobre el que actúa el alumno
   * @param learnerId alumno que actúa
   * @return dueño de la nota, o vacío si no existe o es de otro alumno */
  public Optional<PublishedEvaluationOwner> ownerFor(UUID attemptId, UUID learnerId) {
    return published
        .findOwnerByAttempt(attemptId)
        .filter(owner -> owner.learnerId().equals(learnerId));
  }

  private LearnerEvaluation toView(PublishedLearnerEvaluation row) {
    return new LearnerEvaluation(
        row.attemptId(),
        row.courseCohortId(),
        new LearnerEvaluation.Summary(
            row.score(),
            row.rubricVersionId(),
            row.createdAt(),
            corrections.findCurrentScore(row.id()).orElse(null)),
        Optional.ofNullable(row.transcriptJson()).map(this::readJson).orElse(null),
        row.dimensions().stream()
            .map(dim -> new LearnerEvaluation.Dimension(
                dim.dimensionKey(),
                dim.label(),
                dim.weight(),
                dim.score(),
                row.justifications().get(dim.dimensionKey())))
            .toList());
  }

  private JsonNode readJson(String json) {
    try {
      return mapper.readTree(json);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("Transcripción guardada ilegible", e);
    }
  }
}
