package ar.edu.utn.frc.tup.piv.llm.provider.toxicity;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.AiProviderAdapter;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.CredentialField;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ModelDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCapabilities;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureNormalizer;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Servicio propio de toxicidad (modelo ONNX {@code multilingual-toxicity-small}
 * en su contenedor aparte). Existe para que ese servicio se pueda dar de alta
 * como proveedor desde Back Office: la URL y la API key viven en la credencial
 * (la key va al Vault), y el modelo se asigna a la moderación social. No genera
 * texto: la clasificación la hace el clasificador de moderación con esa misma
 * credencial, así que {@code invoke} no está soportado. */
final class OnnxToxicityProviderAdapter implements AiProviderAdapter {
  /** Clave del proveedor; coincide con el id del clasificador de moderación. */
  static final String PROVIDER_KEY = "onnx-toxicity";
  /** Único modelo que ofrece el servicio. */
  static final String MODEL_ID = "multilingual-toxicity-small";
  /** Nombre del campo de credencial con la URL base. */
  static final String BASE_URL_FIELD = "baseUrl";
  /** Nombre del campo de credencial con la API key. */
  static final String API_KEY_FIELD = "apiKey";
  /** Ruta del contrato v1 del servicio. */
  static final String CLASSIFY_PATH = "/api/v1/toxicity/classify";
  /** Cabecera con la API key del servicio. */
  static final String API_KEY_HEADER = "X-API-Key";
  /** Fragmento que identifica al modelo en cualquier prefijo de organización. */
  private static final String MODEL_MARKER = "multilingual-toxicity";
  /** Texto mínimo con el que se prueba la credencial. */
  private static final String PROBE_TEXT = "ok";
  /** Timeout de conexión para todas las llamadas. */
  private static final int CONNECT_TIMEOUT_SECONDS = 10;
  /** Cubre el arranque en frío del servicio (11 a 13 s con 0 réplicas) y queda por
   * debajo del corte de 25 s del API Gateway: si el alta tarda más, el cliente ya
   * cortó y la credencial se guardaría igual. Vencido, no se guarda nada. */
  private static final int PROBE_TIMEOUT_SECONDS = 20;
  /** Las siete probabilidades del contrato v1 (las mismas que exige el
   * clasificador). */
  static final List<String> SCORE_NAMES = List.of(
      "toxicity", "severe_toxicity", "obscene", "threat", "insult", "identity_attack", "sexual_explicit");
  /** Cota mínima de una probabilidad. */
  private static final double MIN_SCORE = 0.0;
  /** Cota máxima de una probabilidad. */
  private static final double MAX_SCORE = 1.0;
  /** Límite inferior (inclusive) de los códigos HTTP de éxito. */
  private static final int HTTP_SUCCESS_LOWER_BOUND = 200;
  /** Límite superior (exclusivo) de los códigos HTTP de éxito. */
  private static final int HTTP_SUCCESS_UPPER_BOUND_EXCLUSIVE = 300;
  /** Solo descubre modelos: no genera texto ni embeddings. */
  private static final ProviderCapabilities CAPABILITIES =
      new ProviderCapabilities(true, false, false, false, false, false, false, false, false);

  /** Serializador y lector JSON. */
  private final ObjectMapper json;
  /** Cliente HTTP hacia el servicio. */
  private final HttpClient http;
  /** Tiempo máximo de la prueba de credencial. */
  private final Duration probeTimeout;

  OnnxToxicityProviderAdapter(ObjectMapper jsonParam) {
    this(jsonParam, Duration.ofSeconds(PROBE_TIMEOUT_SECONDS));
  }

  OnnxToxicityProviderAdapter(ObjectMapper jsonParam, Duration probeTimeoutParam) {
    this.json = jsonParam;
    this.probeTimeout = probeTimeoutParam;
    this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(CONNECT_TIMEOUT_SECONDS)).build();
  }

  @Override
  public ProviderDescriptor descriptor() {
    return new ProviderDescriptor(
        PROVIDER_KEY,
        "Toxicidad ONNX (moderación)",
        "1",
        List.of(
            new CredentialField(BASE_URL_FIELD, "URL base", false, true, "https://<servicio>.azurecontainerapps.io"),
            new CredentialField(API_KEY_FIELD, "API key", true, true, "Nunca se devuelve al cliente")),
        CAPABILITIES);
  }

  @Override
  public void validate(ProviderCredentialMaterial credential) {
    if (!PROVIDER_KEY.equals(credential.providerKey())) {
      throw invalidConfiguration("INVALID_CREDENTIAL", "La credencial debe usar provider_key=" + PROVIDER_KEY);
    }
    String baseUrl = credential.configuration(BASE_URL_FIELD);
    if (baseUrl == null || baseUrl.isBlank() || !ToxicityUrls.isSafe(baseUrl.trim())) {
      throw invalidConfiguration("INVALID_CONFIGURATION", "baseUrl debe ser una URL HTTPS válida");
    }
    String apiKey = credential.secret(API_KEY_FIELD);
    if (apiKey == null || apiKey.isBlank()) {
      throw invalidConfiguration("INVALID_CREDENTIAL", "apiKey es obligatoria");
    }
    if (apiKey.strip().chars().anyMatch(Character::isISOControl)) {
      throw invalidConfiguration(
          "INVALID_CREDENTIAL", "apiKey tiene caracteres que no pueden ir en una cabecera");
    }
  }

  /** Prueba la URL y la key con una clasificación mínima y ofrece el único modelo.
   * La conexión puede tardar el arranque en frío del servicio.
   * @param credential URL y key a probar
   * @return el modelo de toxicidad */
  @Override
  public List<ModelDescriptor> discoverModels(ProviderCredentialMaterial credential) {
    validate(credential);
    String body = post(credential, PROBE_TEXT, probeTimeout);
    if (!hasScores(body)) {
      // Un 200 que no trae scores es otro servidor detrás de la URL: es un error de
      // configuración (422), no un proveedor caído (503).
      throw invalidConfiguration(
          "INVALID_CONFIGURATION", "La URL no responde como el servicio de toxicidad");
    }
    return List.of(new ModelDescriptor(MODEL_ID, MODEL_ID, null, CAPABILITIES, Map.of()));
  }

  @Override
  public ProviderReply invoke(ProviderCredentialMaterial credential, ProviderInvocation invocation) {
    throw new ProviderException(
        "UNSUPPORTED_OPERATION", "El proveedor " + PROVIDER_KEY + " solo clasifica toxicidad; no genera texto", null,
        ProviderFailure.of(ProviderFailureCategory.INVALID_REQUEST));
  }

  @Override
  public boolean isRegistrable(Map<String, String> configuration, String modelId) {
    return modelId != null && modelId.toLowerCase(Locale.ROOT).contains(MODEL_MARKER);
  }

  @Override
  public boolean registersEmbeddings(Map<String, String> configuration) {
    return false;
  }

  private String post(ProviderCredentialMaterial credential, String text, Duration timeout) {
    try {
      HttpRequest request =
          HttpRequest.newBuilder(URI.create(endpoint(credential)))
              .timeout(timeout)
              .header("Content-Type", "application/json")
              // Sin espacios ni salto de línea en los extremos (al pegar la key).
              .header(API_KEY_HEADER, credential.secret(API_KEY_FIELD).strip())
              .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(Map.of("text", text))))
              .build();
      HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
      int status = response.statusCode();
      if (status < HTTP_SUCCESS_LOWER_BOUND || status >= HTTP_SUCCESS_UPPER_BOUND_EXCLUSIVE) {
        throw new ProviderException(
            "PROVIDER_HTTP_" + status, "El servicio respondió HTTP " + status, null, ProviderFailure.http(status));
      }
      return response.body();
    } catch (IOException exception) {
      throw connectionFailed(exception);
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
      throw connectionFailed(exception);
    }
  }

  /** Misma exigencia que el clasificador: las siete probabilidades,
   * numéricas y en [0, 1].
   * @param body respuesta del servicio
   * @return si responde como el servicio de toxicidad */
  private boolean hasScores(String body) {
    try {
      JsonNode scores = body == null ? null : json.readTree(body).path("scores");
      if (scores == null || !scores.isObject()) {
        return false;
      }
      for (String name : SCORE_NAMES) {
        JsonNode value = scores.get(name);
        if (value == null || !value.isNumber() || !Double.isFinite(value.doubleValue())
            || value.doubleValue() < MIN_SCORE || value.doubleValue() > MAX_SCORE) {
          return false;
        }
      }
      return true;
    } catch (IOException unreadable) {
      return false;
    }
  }

  private static String endpoint(ProviderCredentialMaterial credential) {
    return credential.configuration(BASE_URL_FIELD).trim().replaceFirst("/+$", "") + CLASSIFY_PATH;
  }

  private static ProviderException invalidConfiguration(String code, String message) {
    return new ProviderException(code, message, null,
        ProviderFailure.of(ProviderFailureCategory.INVALID_CONFIGURATION));
  }

  private static ProviderException connectionFailed(Exception cause) {
    ProviderFailure failure =
        ProviderFailureNormalizer.normalize("sin detalle", cause, ignored -> ProviderFailure.UNKNOWN).metadata();
    return new ProviderException(
        "PROVIDER_CONNECTION_FAILED", "No se pudo conectar con el servicio de toxicidad", cause, failure);
  }
}
