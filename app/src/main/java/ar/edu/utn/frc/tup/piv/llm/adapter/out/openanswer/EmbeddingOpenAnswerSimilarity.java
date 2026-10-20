package ar.edu.utn.frc.tup.piv.llm.adapter.out.openanswer;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.OpenAnswerSimilarityPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.OperationDeadline;
import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.AiCorrectionUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.VectorCosine;
import java.time.Duration;
import java.util.List;

/**
 * Similitud por embeddings (LLM-EP12-H02): vectoriza la respuesta como
 * consulta y el material como documentos con el modelo de {@code embedding},
 * por el AI Gateway y con el presupuesto del corrector (OPEN_ANSWER_GRADER),
 * y devuelve el coseno con el fragmento más cercano. No toca el RAG ni guarda
 * vectores. Cada llamada queda en el registro con el corrector y el curso, y
 * así cuenta para la bolsa del curso (L7).
 */
public final class EmbeddingOpenAnswerSimilarity implements OpenAnswerSimilarityPort {

  /** Vectorización por el AI Gateway. */
  private final EmbeddingInvocationService embeddings;

  /** Espera máxima de cada intento, dentro del plazo. */
  private final Duration timeout;

  /** @param embeddingsParam vectorización por el AI Gateway
   * @param timeoutParam espera máxima de cada llamada */
  public EmbeddingOpenAnswerSimilarity(
      EmbeddingInvocationService embeddingsParam, Duration timeoutParam) {
    this.embeddings = embeddingsParam;
    this.timeout = timeoutParam;
  }

  // Las dos llamadas comparten el plazo del camino con IA (cada intento espera
  // a lo sumo lo que queda) y no gastan del presupuesto del RAG (#240).
  /** {@inheritDoc} */
  @Override
  public double similarity(
      String studentAnswer, List<String> references, OperationDeadline deadline) {
    try {
      var attribution = AiCallScope.current();
      float[] answer = embeddings.embed(
          studentAnswer, timeout, attribution, deadline, ModelFunction.OPEN_ANSWER_GRADER).vector();
      double best = -1;
      for (EmbeddingResult reference
          : embeddings.embedBatch(
              references, timeout, attribution, deadline, ModelFunction.OPEN_ANSWER_GRADER)) {
        if (reference != null && reference.vector() != null && reference.vector().length > 0) {
          best = Math.max(best, VectorCosine.between(answer, reference.vector()));
        }
      }
      if (best < 0) {
        throw new IllegalStateException("Ningún fragmento de referencia se pudo vectorizar");
      }
      return best;
    } catch (RuntimeException failure) {
      throw new AiCorrectionUnavailableException(
          "Similitud por embeddings no disponible (" + failure.getClass().getSimpleName() + ")",
          failure);
    }
  }
}
