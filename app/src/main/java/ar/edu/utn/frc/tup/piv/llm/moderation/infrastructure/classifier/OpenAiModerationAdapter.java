package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassifierInput;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationReasonCode;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ProviderConfig;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.client.ModerationApiRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.client.ModerationApiResponse;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.client.ModerationResponseParser;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.client.ModerationResultItem;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** EP-08 / H04-02: omni-moderation (OpenAI). Score: el mayor de acoso, odio y
 * violencia aunque no esté marcado; sobre él se calibra (H05-05). Un fallo se
 * relanza para que el Round Robin pruebe el siguiente. Marcado por omni con
 * score bajo nuestra media queda BAJA a propósito (ver SeverityClassifier).
 * La fábrica M1 aporta resiliencia y sesión física al transporte. */
@Component
@Profile("!demo")
public class OpenAiModerationAdapter implements MeteredClassifier {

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

  /** omni no informa tokens: el gateway estima la entrada.
   * No pensado para extensión.
   * @param request candidato y contexto
   * @return score mayor de las categorías, si omni lo marcó y sin uso */
  @Override
  public Metered classifyMetered(ClassificationRequest request) {
    String response =
        ClassifierHttp.call(
            PROVIDER, model,
            () ->
                restClient
                    .post()
                    .uri("/v1/moderations")
                    .body(new ModerationApiRequest(ClassifierInput.render(request), model))
                    .retrieve()
                    .body(String.class));
    ClassifierHttp.usage(null, null);
    return ClassifierHttp.parsed(() -> classifyResponse(ModerationResponseParser.parse(response)));
  }

  private static Metered classifyResponse(ModerationApiResponse response) {
    if (response == null || response.results() == null || response.results().isEmpty()) {
      throw new IllegalStateException(PROVIDER + " returned no result");
    }
    ModerationResultItem item = response.results().get(0);
    if (item == null || item.flagged() == null) {
      throw new IllegalStateException(PROVIDER + " returned no verdict");
    }
    Map<String, Double> scores = item.categoryScores() != null ? item.categoryScores() : Map.of();
    if (scores.values().stream().anyMatch(score -> score == null || !Double.isFinite(score)
        || score < 0.0 || score > 1.0)) {
      throw new IllegalStateException(PROVIDER + " returned invalid scores");
    }

    boolean flagged = Boolean.TRUE.equals(item.flagged());
    if (!flagged && !markedCategories(item).isEmpty()) {
      throw new IllegalStateException(PROVIDER + " returned contradictory evidence");
    }
    Top top = highest(scores, SCORED_CATEGORIES);
    if (flagged) {
      // Una categoría marcada fuera de las calibradas (self-harm,
      // sexual/minors...) manda: con el score bajo de acoso la
      // severidad la publicaría como BAJA.
      List<String> marked = markedCategories(item);
      Top topMarked = highest(scores, marked);
      if (topMarked.score() > top.score()) {
        top = topMarked;
      }
      if (top.category() == null) {
        // Marcado sin scores: la categoría sale de lo que omni marcó, nunca
        // CLEAN. Marcado sin ninguna categoría es una respuesta rota.
        if (marked.isEmpty()) {
          throw new IllegalStateException(PROVIDER + " flagged without a category");
        }
        throw new IllegalStateException(PROVIDER + " flagged without usable scores");
      }
    }
    String category =
        flagged
            ? top.category().toUpperCase(Locale.ROOT).replace('/', '_')
            : ModerationReasonCode.CLEAN;
    return new Metered(new ClassificationResult(top.score(), flagged, category, PROVIDER), null);
  }

  /** No pensado para extensión.
   * @return {@link #PROVIDER} */
  @Override
  public String providerId() {
    return PROVIDER;
  }

  /** El modelo configurado hace de huella: con un nombre como
   * {@code omni-moderation-latest} el proveedor puede cambiar lo que hay
   * detrás sin avisar, por eso cada respuesta guardada lleva su fecha. No
   * pensado para extensión.
   * @return con qué responde omni */
  @Override
  public Optional<ProviderConfig> config() {
    return Optional.of(new ProviderConfig(PROVIDER, model, model));
  }

  /** @param scores score por categoría
   * @param categories categorías a comparar
   * @return la de mayor score (categoría null y 0 si no hay ninguna) */
  private static Top highest(Map<String, Double> scores, List<String> categories) {
    String best = null;
    double bestScore = 0.0;
    for (String category : categories) {
      Double score = scores.get(category);
      if (score != null && score > bestScore) {
        bestScore = score;
        best = category;
      }
    }
    return new Top(best, bestScore);
  }

  /** @param item resultado de omni
   * @return las categorías que omni marcó como verdaderas, en orden alfabético
   *     para que el resultado no dependa del orden del JSON */
  private static List<String> markedCategories(ModerationResultItem item) {
    Map<String, Boolean> categories = item.categories() != null ? item.categories() : Map.of();
    return categories.entrySet().stream()
        .filter(e -> Boolean.TRUE.equals(e.getValue()))
        .map(Map.Entry::getKey)
        .sorted()
        .toList();
  }

  /** @param category categoría de omni, o null
   * @param score su score */
  private record Top(String category, double score) { }
}
