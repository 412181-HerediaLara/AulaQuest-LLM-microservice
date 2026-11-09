package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.application.service.FixedModelEmbeddingService;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Calcula el embedding de la pregunta sin lanzar si el modelo falla. */
@Component
public class HelpQuestionEmbedder {

  /** Logger. */
  private static final Logger LOG = LoggerFactory.getLogger(HelpQuestionEmbedder.class);

  /** Servicio de embeddings (AI Gateway). */
  private final FixedModelEmbeddingService embeddingService;

  /** Timeout del embedding. */
  private final long timeoutMs;

  /**
   * @param embeddingServiceParam servicio de embeddings
   * @param timeoutMsParam timeout del embedding
   */
  public HelpQuestionEmbedder(
      FixedModelEmbeddingService embeddingServiceParam,
      @Value("${llm.help.chat.embedding-timeout-ms:8000}") long timeoutMsParam) {
    this.embeddingService = embeddingServiceParam;
    this.timeoutMs = timeoutMsParam;
  }

  /**
   * @param message pregunta
   * @param userId usuario al que se atribuye la llamada
   * @return el vector, o vacío si el modelo falla, expira o no devuelve vector
   */
  Optional<float[]> embed(String message, UUID userId) {
    try {
      EmbeddingResult embedding = AiCallScope.with(
          new AiCallAttribution(AiCallDomain.PLATFORM, null, userId),
          () -> embeddingService.embedQuery(message, Duration.ofMillis(timeoutMs)));
      return Optional.ofNullable(embedding == null ? null : embedding.vector());
    } catch (RuntimeException e) {
      LOG.warn("No se pudo calcular el embedding de la pregunta de ayuda: {}", e.getClass().getSimpleName());
      return Optional.empty();
    }
  }
}
