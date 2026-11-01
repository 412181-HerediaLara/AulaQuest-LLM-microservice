package ar.edu.utn.frc.tup.piv.llm.provider.toxicity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Pruebas del proveedor del servicio de toxicidad contra un servidor HTTP local. */
class OnnxToxicityProviderAdapterTest {

  private static final String API_KEY = "clave-de-prueba-que-no-debe-filtrarse";
  private static final String OK_BODY =
      "{\"model\":\"multilingual-toxicity-small\",\"scores\":{\"toxicity\":0.01,\"severe_toxicity\":0.0,"
          + "\"obscene\":0.0,\"threat\":0.0,\"insult\":0.0,\"identity_attack\":0.0,\"sexual_explicit\":0.0}}";

  private final ObjectMapper json = new ObjectMapper();
  private HttpServer server;
  private final AtomicReference<String> requestBody = new AtomicReference<>();
  private final AtomicReference<String> requestKey = new AtomicReference<>();
  private final AtomicReference<String> requestAuthorization = new AtomicReference<>();
  private final AtomicReference<String> requestPath = new AtomicReference<>();
  private volatile int status = 200;
  private volatile String responseBody = OK_BODY;
  private volatile long delayMs;
  private boolean stopped;
  private OnnxToxicityProviderAdapter adapter;

  @BeforeEach
  void setUp() throws IOException {
    server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext("/", exchange -> {
      requestPath.set(exchange.getRequestURI().getPath());
      requestKey.set(exchange.getRequestHeaders().getFirst("X-API-Key"));
      requestAuthorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
      requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
      if (delayMs > 0) {
        try {
          Thread.sleep(delayMs);
        } catch (InterruptedException interrupted) {
          Thread.currentThread().interrupt();
        }
      }
      byte[] bytes = responseBody.getBytes(StandardCharsets.UTF_8);
      exchange.getResponseHeaders().add("Content-Type", "application/json");
      exchange.sendResponseHeaders(status, bytes.length);
      exchange.getResponseBody().write(bytes);
      exchange.close();
    });
    server.start();
    adapter = new OnnxToxicityProviderAdapter(json);
  }

  @AfterEach
  void tearDown() {
    if (!stopped) {
      server.stop(0);
    }
  }

  private ProviderCredentialMaterial credential() {
    return credential("http://127.0.0.1:" + server.getAddress().getPort(), API_KEY);
  }

  private static ProviderCredentialMaterial credential(String baseUrl, String apiKey) {
    Map<String, String> configuration = baseUrl == null ? Map.of() : Map.of("baseUrl", baseUrl);
    Map<String, String> secrets = apiKey == null ? Map.of() : Map.of("apiKey", apiKey);
    return new ProviderCredentialMaterial("onnx-toxicity", configuration, secrets);
  }

  @Test
  void theDescriptorAsksForTheUrlAndASecretKeyAndOnlyDiscoversModels() {
    var descriptor = adapter.descriptor();

    assertThat(descriptor.key()).isEqualTo("onnx-toxicity");
    assertThat(descriptor.credentialFields()).hasSize(2);
    assertThat(descriptor.credentialFields())
        .anySatisfy(field -> {
          assertThat(field.key()).isEqualTo("baseUrl");
          assertThat(field.secret()).isFalse();
          assertThat(field.required()).isTrue();
        })
        .anySatisfy(field -> {
          assertThat(field.key()).isEqualTo("apiKey");
          assertThat(field.secret()).isTrue();
          assertThat(field.required()).isTrue();
        });
    assertThat(descriptor.capabilities().modelDiscovery()).isTrue();
    assertThat(descriptor.capabilities().streaming()).isFalse();
    assertThat(descriptor.capabilities().structuredJson()).isFalse();
  }

  @Test
  void validatesAnHttpsUrlAndAKeyWithoutCallingTheNetwork() {
    adapter.validate(credential("https://tpi-llm-toxicity.example.azurecontainerapps.io/", API_KEY));
    adapter.validate(credential("http://localhost:8080", API_KEY));
    adapter.validate(credential("http://127.0.0.1:8080", API_KEY));
    assertThat(requestPath.get()).isNull();
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "   ", "http://tpi-llm-toxicity.example.com", "ftp://x.example.com", "no-es-una-url",
      "https://", "http://10.0.0.5:8080"})
  void rejectsAnUnsafeOrMalformedUrl(String baseUrl) {
    assertThatThrownBy(() -> adapter.validate(credential(baseUrl, API_KEY)))
        .isInstanceOfSatisfying(ProviderException.class, failure -> {
          assertThat(failure.code()).isEqualTo("INVALID_CONFIGURATION");
          assertThat(failure.category()).isEqualTo(ProviderFailureCategory.INVALID_CONFIGURATION);
        });
  }

  @Test
  void rejectsAMissingUrlAMissingKeyAndAForeignProviderKey() {
    assertThatThrownBy(() -> adapter.validate(credential(null, API_KEY)))
        .isInstanceOfSatisfying(ProviderException.class, f -> assertThat(f.code()).isEqualTo("INVALID_CONFIGURATION"));
    assertThatThrownBy(() -> adapter.validate(credential("https://x.example.com", null)))
        .isInstanceOfSatisfying(ProviderException.class, f -> assertThat(f.code()).isEqualTo("INVALID_CREDENTIAL"));
    assertThatThrownBy(() -> adapter.validate(credential("https://x.example.com", "  ")))
        .isInstanceOfSatisfying(ProviderException.class, f -> assertThat(f.code()).isEqualTo("INVALID_CREDENTIAL"));
    assertThatThrownBy(() -> adapter.validate(
        new ProviderCredentialMaterial("openai-compatible", Map.of("baseUrl", "https://x.example.com"),
            Map.of("apiKey", API_KEY))))
        .isInstanceOfSatisfying(ProviderException.class, f -> assertThat(f.code()).isEqualTo("INVALID_CREDENTIAL"));
  }

  @Test
  void discoveryProbesTheServiceWithTheApiKeyHeaderAndOffersTheSingleModel() throws IOException {
    var models = adapter.discoverModels(credential());

    assertThat(models).hasSize(1);
    assertThat(models.getFirst().modelId()).isEqualTo("multilingual-toxicity-small");
    assertThat(requestPath.get()).isEqualTo("/api/v1/toxicity/classify");
    assertThat(requestKey.get()).isEqualTo(API_KEY);
    assertThat(requestAuthorization.get()).isNull();
    assertThat(json.readTree(requestBody.get()).path("text").asText()).isEqualTo("ok");
  }

  @Test
  void aTrailingSlashInTheUrlDoesNotDoubleTheSlash() {
    adapter.discoverModels(credential("http://127.0.0.1:" + server.getAddress().getPort() + "///", API_KEY));

    assertThat(requestPath.get()).isEqualTo("/api/v1/toxicity/classify");
  }

  @ParameterizedTest
  @CsvSource({
      "401, PROVIDER_HTTP_401, ACCESS_DENIED",
      "403, PROVIDER_HTTP_403, ACCESS_DENIED",
      "404, PROVIDER_HTTP_404, RESOURCE_NOT_FOUND",
      "400, PROVIDER_HTTP_400, INVALID_REQUEST",
      "429, PROVIDER_HTTP_429, CAPACITY_LIMITED",
      "500, PROVIDER_HTTP_500, PROVIDER_FAILURE",
      "503, PROVIDER_HTTP_503, PROVIDER_FAILURE"})
  void anHttpErrorRejectsTheCredentialWithItsOwnCodeAndCategory(int httpStatus, String code, String category) {
    status = httpStatus;
    responseBody = "{\"error\":\"x\",\"message\":\"x\"}";

    assertThatThrownBy(() -> adapter.discoverModels(credential()))
        .isInstanceOfSatisfying(ProviderException.class, failure -> {
          assertThat(failure.code()).isEqualTo(code);
          assertThat(failure.category()).isEqualTo(ProviderFailureCategory.valueOf(category));
          assertThat(failure.metadata().httpStatus()).isEqualTo(httpStatus);
        });
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "no es json", "[]", "{}", "{\"scores\":[]}", "{\"scores\":\"alto\"}",
      "{\"scores\":{}}", "{\"scores\":{\"toxicity\":0.1}}",
      "{\"scores\":{\"toxicity\":\"0.1\",\"severe_toxicity\":0,\"obscene\":0,\"threat\":0,\"insult\":0,"
          + "\"identity_attack\":0,\"sexual_explicit\":0}}",
      "{\"scores\":{\"toxicity\":1.5,\"severe_toxicity\":0,\"obscene\":0,\"threat\":0,\"insult\":0,"
          + "\"identity_attack\":0,\"sexual_explicit\":0}}"})
  void aUrlThatIsNotTheToxicityServiceIsAConfigurationErrorNotAnOutage(String body) {
    responseBody = body;

    assertThatThrownBy(() -> adapter.discoverModels(credential()))
        .isInstanceOfSatisfying(ProviderException.class, failure -> {
          // INVALID_CONFIGURATION es uno de los códigos que la API responde con 422.
          assertThat(failure.code()).isEqualTo("INVALID_CONFIGURATION");
          assertThat(failure.category()).isEqualTo(ProviderFailureCategory.INVALID_CONFIGURATION);
          assertThat(failure.metadata().httpStatus()).isNull();
        });
  }

  @Test
  void aSlowServiceFailsWithATimeoutInsteadOfWaitingForever() {
    delayMs = 1500;
    adapter = new OnnxToxicityProviderAdapter(json, Duration.ofMillis(200));

    assertThatThrownBy(() -> adapter.discoverModels(credential()))
        .isInstanceOfSatisfying(ProviderException.class, failure -> {
          assertThat(failure.code()).isEqualTo("PROVIDER_CONNECTION_FAILED");
          assertThat(failure.category()).isEqualTo(ProviderFailureCategory.TIMEOUT);
        });
  }

  @Test
  void aServiceThatIsDownFailsAsATransportProblem() {
    ProviderCredentialMaterial material = credential();
    server.stop(0);
    stopped = true;

    assertThatThrownBy(() -> adapter.discoverModels(material))
        .isInstanceOfSatisfying(ProviderException.class, failure -> {
          assertThat(failure.code()).isEqualTo("PROVIDER_CONNECTION_FAILED");
          assertThat(failure.category()).isEqualTo(ProviderFailureCategory.TRANSPORT_FAILURE);
        });
  }

  @Test
  void theApiKeyNeverAppearsInAnErrorOrItsCause() {
    status = 401;
    responseBody = "{\"error\":\"unauthorized\",\"message\":\"" + API_KEY + "\"}";

    assertThatThrownBy(() -> adapter.discoverModels(credential()))
        .isInstanceOfSatisfying(ProviderException.class, failure -> {
          assertThat(failure.getMessage()).doesNotContain(API_KEY);
          assertThat(failure.toString()).doesNotContain(API_KEY);
          assertThat(failure.metadata().toString()).doesNotContain(API_KEY);
        });
  }

  @Test
  void itDoesNotGenerateText() {
    assertThatThrownBy(() -> adapter.invoke(credential(), null))
        .isInstanceOfSatisfying(ProviderException.class, failure -> {
          assertThat(failure.code()).isEqualTo("UNSUPPORTED_OPERATION");
          assertThat(failure.category()).isEqualTo(ProviderFailureCategory.INVALID_REQUEST);
        });
    assertThatThrownBy(() -> adapter.stream(credential(), null, text -> { }))
        .isInstanceOf(ProviderException.class);
  }

  @Test
  void itRegistersOnlyTheToxicityModelAndNeverEmbeddings() {
    assertThat(adapter.isRegistrable(Map.of(), "multilingual-toxicity-small")).isTrue();
    assertThat(adapter.isRegistrable(Map.of(), "Horizon-Labs/Multilingual-Toxicity-Small")).isTrue();
    assertThat(adapter.isRegistrable(Map.of(), "gpt-4o")).isFalse();
    assertThat(adapter.isRegistrable(Map.of(), null)).isFalse();
    assertThat(adapter.registersEmbeddings(Map.of())).isFalse();
  }

  @ParameterizedTest
  @ValueSource(strings = {"http://[::1]:8080", "http://127.0.0.2:8080"})
  void loopbackOverHttpIsAcceptedIncludingIpv6(String baseUrl) {
    adapter.validate(credential(baseUrl, API_KEY));
  }

  @Test
  void aKeyPastedWithANewlineIsSentClean() {
    adapter.discoverModels(credential("http://127.0.0.1:" + server.getAddress().getPort(), " " + API_KEY + "\n"));

    assertThat(requestKey.get()).isEqualTo(API_KEY);
  }

  @Test
  void aKeyWithControlCharactersInsideIsRejectedAsACredentialError() {
    assertThatThrownBy(() -> adapter.validate(credential("https://x.example.com", "abc\r\ndef")))
        .isInstanceOfSatisfying(ProviderException.class, failure -> {
          assertThat(failure.code()).isEqualTo("INVALID_CREDENTIAL");
          assertThat(failure.getMessage()).doesNotContain("abc");
        });
  }
}
