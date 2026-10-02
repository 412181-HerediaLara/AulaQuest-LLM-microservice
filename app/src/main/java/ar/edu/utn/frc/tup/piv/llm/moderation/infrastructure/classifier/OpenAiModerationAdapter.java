package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationReasonCode;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationClassifierPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.client.ContextualModerationClientAdapter.ModerationApiRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.client.ContextualModerationClientAdapter.ModerationApiResponse;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.client.ContextualModerationClientAdapter.ModerationResultItem;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** EP-08 / H04-02: omni-moderation (OpenAI). El score es el mayor de acoso,
 * odio y violencia aunque no esté marcado: sobre él se calibran los umbrales
 * (H05-05). Un fallo se relanza para que el Round Robin pruebe el siguiente. */
@Component
@Profile("!demo")
public class OpenAiModerationAdapter implements ModerationClassifierPort {

  /** Id del proveedor (claves de severidad y breaker). */
  public static final String PROVIDER = "omni-moderation";

  /** Categorías de omni que forman el score. */
  static final List<String> SCORED_CATEGORIES =
      List.of("harassment", "harassment/threatening", "hate", "hate/threatening", "violence");

  /** Cliente HTTP hacia OpenAI. */
  private final RestClient restClient;
  /** Modelo de moderación. */
  private final String model;

  /** @param baseUrl URL base de OpenAI
   * @param apiKey API key, solo desde el entorno
   * @param modelParam modelo de moderación
   * @param timeoutMs timeout de lectura, en ms */
  @Autowired
  public OpenAiModerationAdapter(
      @Value("${llm.moderation.classifiers.omni.base-url:https://api.openai.com}") String baseUrl,
      @Value("${llm.moderation.classifiers.omni.api-key:}") String apiKey,
      @Value("${llm.moderation.classifiers.omni.model:omni-moderation-latest}") String modelParam,
      @Value("${llm.moderation.classifiers.omni.timeout-ms:300}") int timeoutMs) {
    this(ClassifierHttp.client(baseUrl, apiKey, timeoutMs), modelParam);
  }

  /** @param restClientParam cliente HTTP ya configurado
   * @param modelParam modelo de moderación */
  OpenAiModerationAdapter(RestClient restClientParam, String modelParam) {
    this.restClient = restClientParam;
    this.model = modelParam;
  }

  /** No pensado para extensión.
   * @param request candidato y contexto
   * @return score mayor de las categorías y si omni lo marcó */
  @Override
  public ClassificationResult classify(ClassificationRequest request) {
    ModerationApiResponse response =
        ClassifierHttp.call(
            PROVIDER,
            () ->
                restClient
                    .post()
                    .uri("/v1/moderations")
                    .body(new ModerationApiRequest(ClassifierInput.render(request), model))
                    .retrieve()
                    .body(ModerationApiResponse.class));

    if (response == null || response.results() == null || response.results().isEmpty()) {
      throw new IllegalStateException(PROVIDER + " returned no result");
    }
    ModerationResultItem item = response.results().get(0);
    Map<String, Double> scores = item.categoryScores() != null ? item.categoryScores() : Map.of();

    String topCategory = null;
    double topScore = 0.0;
    for (String category : SCORED_CATEGORIES) {
      Double score = scores.get(category);
      if (score != null && score > topScore) {
        topScore = score;
        topCategory = category;
      }
    }
    boolean flagged = Boolean.TRUE.equals(item.flagged());
    String category =
        flagged && topCategory != null
            ? topCategory.toUpperCase(Locale.ROOT).replace('/', '_')
            : ModerationReasonCode.CLEAN;
    return new ClassificationResult(topScore, flagged, category, PROVIDER);
  }
}
