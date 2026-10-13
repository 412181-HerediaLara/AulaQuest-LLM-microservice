package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.PublishedEvaluationRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.PublishedEvaluationRepository.EvaluationExplanation;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.PublishedEvaluationRepository.EvaluationRow;
import ar.edu.utn.frc.tup.piv.llm.application.model.LearnerEvaluation;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationCorrectionPort;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Consulta de la nota de un intento por parte de su alumno (US #4423, CA4 y
 * CA5). Un intento ajeno se trata igual que uno inexistente. */
@Service
public class LearnerEvaluationQueryService {
  /** Evaluaciones publicadas, append-only. */
  private final PublishedEvaluationRepository published;
  /** Lee la transcripción guardada como JSON. */
  private final ObjectMapper mapper;
  /** Correcciones docentes, que definen la nota vigente. */
  private final EvaluationCorrectionPort corrections;

  /** @param publishedParam evaluaciones publicadas
   * @param mapperParam mapper Jackson para la transcripción
   * @param correctionsParam correcciones docentes */
  public LearnerEvaluationQueryService(
      PublishedEvaluationRepository publishedParam,
      ObjectMapper mapperParam,
      EvaluationCorrectionPort correctionsParam) {
    this.published = publishedParam;
    this.mapper = mapperParam;
    this.corrections = correctionsParam;
  }

  /** @param attemptId intento consultado
   * @param learnerId alumno que consulta
   * @return la nota del intento, o vacío si no existe o es de otro alumno */
  public Optional<LearnerEvaluation> findForLearner(UUID attemptId, UUID learnerId) {
    return published
        .findByAttempt(attemptId)
        .filter(row -> row.learnerId().equals(learnerId))
        .map(this::toView);
  }

  private LearnerEvaluation toView(EvaluationRow row) {
    Optional<EvaluationExplanation> explanation = published.findExplanation(row.id());
    Map<String, String> justifications =
        explanation.map(EvaluationExplanation::justifications).orElse(Map.of());
    return new LearnerEvaluation(
        row.attemptId(),
        row.courseCohortId(),
        new LearnerEvaluation.Summary(
            row.score(),
            row.rubricVersionId(),
            row.createdAt(),
            corrections.findCurrentScore(row.id()).orElse(null)),
        explanation.map(EvaluationExplanation::transcriptJson).map(this::readJson).orElse(null),
        row.dimensions().stream()
            .map(dim -> new LearnerEvaluation.Dimension(
                dim.dimensionKey(),
                dim.label(),
                dim.weight(),
                dim.score(),
                justifications.get(dim.dimensionKey())))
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
