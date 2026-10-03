package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationClassifierPort;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** EP-08 / H04-02: Llama Guard en Groq. Responde safe, o unsafe y el código de
 * riesgo (S1..S14): score sintético 0 o 1, severidad por categoría (H03-03).
 * Otra respuesta es fallo y el Round Robin prueba el siguiente. Apagado hasta
 * H04-07 (Groq dio de baja llama-guard-4-12b): se prende con
 * llama-guard.enabled=true y el modelo explícito.
 * TODO(MOD-H08): llama directo a Groq, excepción a AGENTS §3.3 hasta M1. */
@Component
@Profile("!demo")
@ConditionalOnProperty(
    prefix = "llm.moderation.classifiers.llama-guard",
    name = "enabled",
    havingValue = "true")
public class GroqLlamaGuardAdapter implements ModerationClassifierPort {

  /** Id del proveedor (claves de severidad y breaker). */
  public static final String PROVIDER = "llama-guard";
  /** Etiqueta de Llama Guard para contenido seguro. */
  private static final String SAFE = "safe";
  /** Etiqueta de Llama Guard para contenido de riesgo. */
  private static final String UNSAFE = "unsafe";

  /** Cliente HTTP hacia Groq. */
  private final RestClient restClient;
  /** Modelo de Llama Guard. */
  private final String model;

  /** @param baseUrl URL base de Groq
   * @param apiKey API key, solo desde el entorno
   * @param modelParam modelo de Llama Guard, obligatorio (confirmar el id en Groq)
   * @param timeoutMs timeout de lectura, en ms
   * @throws IllegalStateException si el modelo está vacío */
  @Autowired
  public GroqLlamaGuardAdapter(
      @Value("${llm.moderation.classifiers.llama-guard.base-url:https://api.groq.com/openai}")
          String baseUrl,
      @Value("${llm.moderation.classifiers.llama-guard.api-key:}") String apiKey,
      @Value("${llm.moderation.classifiers.llama-guard.model:}") String modelParam,
      @Value("${llm.moderation.classifiers.llama-guard.timeout-ms:300}") int timeoutMs) {
    this(ClassifierHttp.client(baseUrl, apiKey, timeoutMs), requireModel(modelParam));
  }

  /** @param modelParam modelo configurado
   * @return el mismo modelo
   * @throws IllegalStateException si está vacío: sin default, para no apuntar
   *     a un modelo dado de baja sin enterarse */
  static String requireModel(String modelParam) {
    if (modelParam == null || modelParam.isBlank()) {
      throw new IllegalStateException(
          "llm.moderation.classifiers.llama-guard.model is required when Llama Guard is enabled");
    }
    return modelParam;
  }

  /** @param restClientParam cliente HTTP ya configurado
   * @param modelParam modelo de Llama Guard */
  GroqLlamaGuardAdapter(RestClient restClientParam, String modelParam) {
    this.restClient = restClientParam;
    this.model = modelParam;
  }

  /** No pensado para extensión.
   * @param request candidato y contexto
   * @return veredicto de Llama Guard en formato común */
  @Override
  public ClassificationResult classify(ClassificationRequest request) {
    ChatResponse response =
        ClassifierHttp.call(
            PROVIDER,
            () ->
                restClient
                    .post()
                    .uri("/v1/chat/completions")
                    .body(
                        new ChatRequest(
                            model, List.of(new Message("user", ClassifierInput.render(request)))))
                    .retrieve()
                    .body(ChatResponse.class));

    String verdict =
        response == null
                || response.choices() == null
                || response.choices().isEmpty()
                || response.choices().get(0).message() == null
            ? null
            : response.choices().get(0).message().content();
    return parse(verdict);
  }

  /** No pensado para extensión.
   * @return {@link #PROVIDER} */
  @Override
  public String providerId() {
    return PROVIDER;
  }

  /** @param verdict respuesta cruda: safe, o unsafe y el código en otra línea
   * @return resultado en formato común
   * @throws IllegalStateException si la respuesta no es ni safe ni unsafe */
  public static ClassificationResult parse(String verdict) {
    String[] lines = verdict == null ? new String[0] : verdict.strip().split("\\s*\\n\\s*");
    String label = lines.length > 0 ? lines[0].toLowerCase(Locale.ROOT) : "";
    if (SAFE.equals(label)) {
      return ClassificationResult.allow(PROVIDER);
    }
    if (UNSAFE.equals(label)) {
      String category =
          lines.length > 1 ? lines[1].split(",")[0].strip().toUpperCase(Locale.ROOT) : "UNSAFE";
      return ClassificationResult.block(category, 1.0, PROVIDER);
    }
    throw new IllegalStateException(PROVIDER + " returned an unrecognised verdict");
  }

  /** @param model modelo de Llama Guard
   * @param messages mensajes del chat */
  record ChatRequest(
      @JsonProperty("model") String model, @JsonProperty("messages") List<Message> messages) { }

  /** @param role rol del mensaje
   * @param content contenido del mensaje */
  @JsonIgnoreProperties(ignoreUnknown = true)
  record Message(@JsonProperty("role") String role, @JsonProperty("content") String content) { }

  /** @param choices respuestas del modelo */
  @JsonIgnoreProperties(ignoreUnknown = true)
  record ChatResponse(@JsonProperty("choices") List<Choice> choices) { }

  /** @param message mensaje de la respuesta */
  @JsonIgnoreProperties(ignoreUnknown = true)
  record Choice(@JsonProperty("message") Message message) { }
}
