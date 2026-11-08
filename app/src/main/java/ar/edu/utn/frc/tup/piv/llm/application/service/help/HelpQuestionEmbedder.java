package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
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

  /** Timeout por defecto en ms. */
  private static final long DEFAULT_TIMEOUT_MS = 8000L;

  /** Servicio de embeddings (AI Gateway). */
  private final EmbeddingInvocationService embeddingService;

  /** Timeout del embedding. */
  @Value("${llm.help.chat.embedding-timeout-ms:8000}")
  private long timeoutMs = DEFAULT_TIMEOUT_MS;

  /** @param embeddingServiceParam servicio de embeddings */
  public HelpQuestionEmbedder(EmbeddingInvocationService embeddingServiceParam) {
    this.embeddingService = embeddingServiceParam;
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
          () -> embeddingService.embed(message, Duration.ofMillis(timeoutMs)));
      return Optional.ofNullable(embedding == null ? null : embedding.vector());
    } catch (RuntimeException e) {
      LOG.warn("No se pudo calcular el embedding de la pregunta de ayuda: {}", e.getClass().getSimpleName());
      return Optional.empty();
    }
  }
}
