package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.client;

import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.ProviderCostScope;
import org.springframework.beans.factory.annotation.Autowired;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ContextualClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationReasonCode;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ContextualModerationPort;
import java.util.Map;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier.ClassifierHttp;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** Adaptador de cliente HTTP para el clasificador contextual externo de
 * moderación (T1 de LLM-S13-H01): - Se conecta vía RestClient al endpoint
 * compatible con OpenAI (omni-moderation-latest) o Groq (gpt-oss-safeguard). -
 * Aplica timeout estricto de conexión (200 ms) y transporte (máximo 300 ms). -
 * Mapea categorías de toxicidad y scores (0.0 a 1.0). - Permite inyección de
 * RestClient personalizado para pruebas con WireMock. */
@Component
public class ContextualModerationClientAdapter implements ContextualModerationPort {

  /** Logger de la clase. */
  private static final Logger LOG =
      LoggerFactory.getLogger(ContextualModerationClientAdapter.class);
  /** Tope de timeout de conexión, aunque se configure uno mayor. */
  private static final int MAX_CONNECT_TIMEOUT_MS = 200;
  /** Existing strict contextual inference deadline. */
  private static final int CLASSIFICATION_TIMEOUT_MS = 300;

  /** Cliente HTTP configurado con timeouts estrictos y autenticación del
   * clasificador. */
  private final RestClient restClient;
  /** Modelo del clasificador contextual a invocar. */
  private final String model;
  /** Shared Gateway in application contexts; absent only in isolated adapter tests. */
  private GatewayExecutor gateway;

  /** @param gatewayParam shared AI Gateway */
  @Autowired
  void setGateway(GatewayExecutor gatewayParam) {
    gateway = gatewayParam;
  }


  /** @param baseUrl URL base del clasificador contextual externo
   * @param apiKey clave de autenticación, o vacía si no requiere
   * @param modelParam modelo del clasificador a invocar
   * @param timeoutMs timeout de lectura; conexión se acota a
   *     {@value #MAX_CONNECT_TIMEOUT_MS} ms */
  @Autowired
  public ContextualModerationClientAdapter(
      @Value("${llm.moderation.contextual.base-url:https://api.openai.com}") String baseUrl,
      @Value("${llm.moderation.contextual.api-key:}") String apiKey,
      @Value("${llm.moderation.contextual.model:omni-moderation-latest}") String modelParam,
      @Value("${llm.moderation.contextual.timeout-ms:300}") int timeoutMs) {
    this.model =
        (modelParam != null && !modelParam.isBlank()) ? modelParam : "omni-moderation-latest";

    SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
    factory.setConnectTimeout(Math.min(MAX_CONNECT_TIMEOUT_MS, timeoutMs));
    factory.setReadTimeout(timeoutMs);

    RestClient.Builder builder =
        RestClient.builder()
            .baseUrl(baseUrl)
            .requestFactory(factory)
            .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE);

    if (apiKey != null && !apiKey.isBlank()) {
      builder.defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey);
    }

    this.restClient = builder.build();
  }

  /** Constructor para pruebas con un {@link RestClient} personalizado (ej.
   * WireMock).
   * @param restClientParam cliente HTTP ya configurado a usar
   * @param modelParam modelo del clasificador a invocar */
  public ContextualModerationClientAdapter(RestClient restClientParam, String modelParam) {
    this.restClient = restClientParam;
    this.model = (modelParam != null && !modelParam.isBlank()) ? modelParam : "omni-moderation-latest";
  }

  /** Invoca al clasificador contextual externo y mapea su respuesta de dominio.
   * No pensado para extensión.
   * @param text texto a clasificar
   * @return el resultado de la clasificación contextual */
  @Override
  public ContextualClassificationResult classify(String text) {
    if (gateway == null || text == null || text.isBlank()) {
      return classifyDirect(text);
    }
    var current = AiCallScope.current();
    var attribution = new AiCallAttribution(
        AiCallDomain.MODERATION,
        current.courseCohortId(), current.userId());
    var spec = new GatewayExecutor.Spec<>(
        new GatewayExecutor.Target(
            ModelFunction.SOCIAL_MODERATION, "openai-moderation", model),
        new GatewayExecutor.Execution<>(
            GatewayUsageLog.estimateTokens(text),
            java.time.Duration.ofMillis(CLASSIFICATION_TIMEOUT_MS),
            new GatewayExecutor.Callbacks<>(
                () -> classifyDirect(text), result -> null, result -> { })),
        new GatewayExecutor.FailurePolicy(
            "Moderation timeout", "Moderation failed",
            ModelTimeoutException::new, false), attribution);
    return ProviderCostScope.with(
        null, () -> gateway.run(spec));
  }

  private ContextualClassificationResult classifyDirect(String text) {
    long start = System.currentTimeMillis();
    if (text == null || text.isBlank()) {
      return ContextualClassificationResult.allow(0);
    }

    ModerationApiRequest request = new ModerationApiRequest(text, model);

    try {
      String responseBody = ClassifierHttp.call("omni-moderation", model,
          () -> restClient.post().uri("/v1/moderations").body(request).retrieve().body(String.class));
      ClassifierHttp.usage(null, null);
      ModerationApiResponse response = ClassifierHttp.parsed(() -> ModerationResponseParser.parse(responseBody));

      long latency = Math.max(1, System.currentTimeMillis() - start);

      if (response == null || response.results() == null || response.results().isEmpty()) {
        LOG.warn("Respuesta vacía o nula del clasificador contextual en {} ms", latency);
        throw new IllegalStateException("Contextual moderation returned no result");
      }

      ModerationResultItem item = response.results().get(0);
      if (item == null || item.flagged() == null) {
        throw new IllegalStateException("Contextual moderation returned no verdict");
      }
      if (item.categoryScores() != null && item.categoryScores().values().stream()
          .anyMatch(score -> score == null || !Double.isFinite(score) || score < 0.0 || score > 1.0)) {
        throw new IllegalStateException("Contextual moderation returned invalid scores");
      }
      boolean flagged = Boolean.TRUE.equals(item.flagged());

      if (!flagged) {
        return ContextualClassificationResult.allow(latency);
      }

      // Identificar categoría con mayor score
      String topCategory = ModerationReasonCode.CONTEXTUAL_BLOCK;
      double topScore = 0.0;
      Map<String, Double> scores = item.categoryScores() != null ? item.categoryScores() : Map.of();

      for (Map.Entry<String, Double> entry : scores.entrySet()) {
        if (entry.getValue() != null && entry.getValue() > topScore) {
          topScore = entry.getValue();
          topCategory = entry.getKey().toUpperCase(java.util.Locale.ROOT);
        }
      }

      LOG.info("Mensaje clasificado como infractor por IA contextual: latency={} ms", latency);

      return ContextualClassificationResult.block(topCategory, topScore, latency, scores);

    } catch (Exception e) {
      long latency = Math.max(1, System.currentTimeMillis() - start);
      LOG.error(
          "Falla al invocar al clasificador contextual externo tras {} ms: {}",
          latency,
          e.getClass().getSimpleName());
      throw e;
    }
  }

  /** No pensado para extensión.
   * @return modelo del clasificador contextual a invocar */
  public String getModel() {
    return model;
  }
}
