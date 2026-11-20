package ar.edu.utn.frc.tup.piv.llm.provider.gemini;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.studentkey.FakeByokModels;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentKeyCatalog;
import ar.edu.utn.frc.tup.piv.llm.provider.ProviderRequestBodies;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;

/**
 * Gemini y la key del alumno (AC-19).
 *
 * <p>El proveedor de estas pruebas es fiel al real: valida el cuerpo contra el esquema REST de
 * {@code generateContent} y rechaza con el mismo 400 lo que Google rechaza ({@code Unknown name "x":
 * Cannot find field.}). Un simulador que acepta cualquier cuerpo no habría visto que {@code store} es un
 * campo de OpenAI y no de Gemini.
 *
 * <p>Gemini no figura entre los proveedores admitidos por defecto. Habilitarlo exige, antes, el checklist
 * de verificación con una cuenta real de Google (manual, documentado en la spec, AC-19): esta clase no lo
 * reemplaza.
 */
class GeminiNoStorageTest {
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final InferenceSettings SETTINGS = new InferenceSettings("test", null, null, null, null, false, 64);
  private static final ProviderCredentialMaterial KEY =
      new ProviderCredentialMaterial("gemini", Map.of(), Map.of("apiKey", "AIzaSyntheticKey0123456789"));

  /** Campos de primer nivel de GenerateContentRequest (REST v1beta). */
  private static final Set<String> REQUEST_FIELDS = Set.of("model", "contents", "systemInstruction", "tools",
      "toolConfig", "safetySettings", "generationConfig", "cachedContent");
  /** Campos de GenerationConfig (REST v1beta). */
  private static final Set<String> GENERATION_FIELDS = Set.of("stopSequences", "responseMimeType", "responseSchema",
      "responseJsonSchema", "responseModalities", "candidateCount", "maxOutputTokens", "temperature", "topP", "topK",
      "seed", "presencePenalty", "frequencyPenalty", "responseLogprobs", "logprobs", "enableEnhancedCivicAnswers",
      "speechConfig", "thinkingConfig", "mediaResolution");

  /** Una respuesta real de generateContent: con modelVersion, responseId y el detalle de tokens. */
  private static final String REPLY = """
      {"candidates":[{"content":{"parts":[{"text":"ok"}],"role":"model"},"finishReason":"STOP","index":0}],
       "usageMetadata":{"promptTokenCount":3,"candidatesTokenCount":1,"totalTokenCount":4,
         "promptTokensDetails":[{"modality":"TEXT","tokenCount":3}]},
       "modelVersion":"gemini-2.5-flash","responseId":"r-123"}""";

  /** Lo que Google contesta a un campo que no conoce: HTTP 400 INVALID_ARGUMENT. */
  private static ProviderException rejected(String detail) {
    return new ProviderException("PROVIDER_HTTP_400", "El proveedor respondió HTTP 400: " + detail, null,
        ProviderFailure.http(400));
  }

  /** El proveedor fiel: cada violación del esquema se devuelve como lo haría Google. */
  private static final class FaithfulGemini implements Function<HttpRequest, String> {
    private final List<JsonNode> bodies = new ArrayList<>();

    @Override
    public String apply(HttpRequest request) {
      if (!"POST".equals(request.method()) || !request.uri().getPath().endsWith(":generateContent")
          || !"generativelanguage.googleapis.com".equals(request.uri().getHost())) {
        throw rejected("no existe ese método");
      }
      if (request.headers().firstValue("x-goog-api-key").filter(value -> !value.isBlank()).isEmpty()) {
        throw new ProviderException("PROVIDER_HTTP_403", "El proveedor respondió HTTP 403", null,
            ProviderFailure.http(403));
      }
      JsonNode body = ProviderRequestBodies.json(request);
      bodies.add(body);
      body.fieldNames().forEachRemaining(name -> {
        if (!REQUEST_FIELDS.contains(name)) {
          throw rejected("Invalid JSON payload received. Unknown name \"" + name + "\": Cannot find field.");
        }
      });
      body.path("generationConfig").fieldNames().forEachRemaining(name -> {
        if (!GENERATION_FIELDS.contains(name)) {
          throw rejected("Invalid JSON payload received. Unknown name \"" + name
              + "\" at 'generation_config': Cannot find field.");
        }
      });
      if (!body.path("contents").isArray() || body.path("contents").isEmpty()) {
        throw rejected("contents is not specified");
      }
      return REPLY;
    }
  }

  private static ProviderInvocation call() {
    return new ProviderInvocation("gemini-2.5-flash", "hello", SETTINGS, Duration.ofSeconds(1));
  }

  // El proveedor fiel

  @Test
  void theFaithfulProviderRejectsWhatTheRealOneRejects() throws IOException {
    var provider = new FaithfulGemini();
    HttpRequest unknownField = HttpRequest.newBuilder(java.net.URI.create(
            "https://generativelanguage.googleapis.com/v1beta/models/m:generateContent"))
        .header("x-goog-api-key", "k").POST(HttpRequest.BodyPublishers.ofString(
            "{\"contents\":[{\"parts\":[{\"text\":\"hi\"}]}],\"store\":false}", StandardCharsets.UTF_8)).build();
    HttpRequest unknownGeneration = HttpRequest.newBuilder(java.net.URI.create(
            "https://generativelanguage.googleapis.com/v1beta/models/m:generateContent"))
        .header("x-goog-api-key", "k").POST(HttpRequest.BodyPublishers.ofString(
            "{\"contents\":[{\"parts\":[{\"text\":\"hi\"}]}],\"generationConfig\":{\"max_tokens\":4}}",
            StandardCharsets.UTF_8)).build();
    HttpRequest noKey = HttpRequest.newBuilder(java.net.URI.create(
            "https://generativelanguage.googleapis.com/v1beta/models/m:generateContent"))
        .POST(HttpRequest.BodyPublishers.ofString("{\"contents\":[{\"parts\":[{\"text\":\"hi\"}]}]}",
            StandardCharsets.UTF_8)).build();

    assertThatThrownBy(() -> provider.apply(unknownField)).isInstanceOf(ProviderException.class)
        .hasMessageContaining("Unknown name \"store\"");
    assertThatThrownBy(() -> provider.apply(unknownGeneration)).isInstanceOf(ProviderException.class)
        .hasMessageContaining("Unknown name \"max_tokens\"");
    assertThatThrownBy(() -> provider.apply(noKey)).isInstanceOf(ProviderException.class)
        .hasMessageContaining("403");
    assertThat(JSON.readTree(REPLY).path("candidates")).isNotEmpty();
  }

  @Test
  void anyOtherCallKeepsTheBodyExactlyAsBeforeAndTheProviderAcceptsIt() {
    var provider = new FaithfulGemini();

    var reply = new GeminiProviderAdapter(JSON, provider).invoke(KEY, call());

    assertThat(reply.text()).isEqualTo("ok");
    JsonNode body = provider.bodies.getFirst();
    assertThat(body.has("store")).isFalse();
    assertThat(body.fieldNames()).toIterable().containsExactlyInAnyOrder("contents", "generationConfig");
  }

  @Test
  void aStudentCallIsAcceptedByTheProviderAndSendsNoFieldGeminiDoesNotKnow() {
    var provider = new FaithfulGemini();
    var invocation = call().withoutProviderStorage();
    var captured = new AtomicReference<ProviderException>();

    try {
      new GeminiProviderAdapter(JSON, provider).invoke(KEY, invocation);
    } catch (ProviderException failure) {
      captured.set(failure);
    }

    assertThat(captured.get()).as("Google rechaza el cuerpo de la key del alumno: %s",
        captured.get() == null ? "" : captured.get().getMessage()).isNull();
    assertThat(provider.bodies).hasSize(1);
    provider.bodies.getFirst().fieldNames().forEachRemaining(name -> assertThat(REQUEST_FIELDS).contains(name));
  }

  // Gemini no se admite por defecto

  @Test
  void geminiIsNotAnAdmittedProviderByDefault() throws Exception {
    Value declared = StudentKeyCatalog.class.getConstructors()[0].getParameters()[0].getAnnotation(Value.class);
    String defaults = declared.value().replaceAll("^.*:(?<default>[^:}]*)}$", "${default}");
    var org = java.util.UUID.randomUUID();
    var models = FakeByokModels.openAiAndGemini();

    var catalog = new StudentKeyCatalog(defaults, "byok-v1", models, false,
        ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentKeySettingsFixtures.allOn());

    assertThat(defaults).isEmpty();
    assertThat(catalog.admitted(org)).extracting(provider -> provider.id()).containsExactly("openai");
    assertThat(catalog.find(org, "gemini")).isEmpty();
    assertThat(new StudentKeyCatalog("openai,gemini", "byok-v1", models, false,
        ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentKeySettingsFixtures.allOn())
        .find(org, "gemini")).isPresent();
  }

  @Test
  void theConfiguredDefaultOfTheServiceAlsoLeavesGeminiOut() throws IOException {
    try (var resource = GeminiNoStorageTest.class.getResourceAsStream("/application.yml")) {
      assertThat(resource).isNotNull();
      String yaml = new String(resource.readAllBytes(), StandardCharsets.UTF_8);

      assertThat(yaml).contains("admitted-providers: ${LLM_STUDENT_KEYS_ADMITTED_PROVIDERS:}");
    }
  }
}
