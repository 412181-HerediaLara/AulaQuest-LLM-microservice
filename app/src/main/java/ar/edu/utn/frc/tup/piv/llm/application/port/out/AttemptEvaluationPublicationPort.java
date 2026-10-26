package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.EvaluationExplanation;
import ar.edu.utn.frc.tup.piv.llm.application.model.PublishedEvaluation;
import java.util.Optional;
import java.util.UUID;

/** Publica la evaluación calculada y su explicación. */
public interface AttemptEvaluationPublicationPort extends AttemptEvaluationLookupPort {
  /** Publishes the evaluation and its explanation atomically.
   * @param evaluation evaluated application model
   * @param explanation safe explanation and trace
   * @return evaluation identifier when inserted */
  Optional<UUID> publish(PublishedEvaluation evaluation, EvaluationExplanation explanation);
}
