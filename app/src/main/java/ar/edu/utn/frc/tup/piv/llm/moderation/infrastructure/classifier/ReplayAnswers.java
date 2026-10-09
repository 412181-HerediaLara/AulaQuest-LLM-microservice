package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ContentHash;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.springframework.core.io.ClassPathResource;

/** Respuestas ya grabadas de un proveedor de moderación, por huella del texto
 * (perfil moderacion-fake). El archivo guarda {@code hash, score, flagged,
 * category} por línea y nunca el texto: la huella es la misma
 * {@link ContentHash#sha256} que usa el servicio de decisión. */
public final class ReplayAnswers {

  /** Carpeta del classpath donde viajan los archivos grabados. */
  public static final String RESOURCE_DIR = "moderation/replay/";

  /** Lector de las líneas JSON. */
  private static final ObjectMapper JSON = new ObjectMapper();

  /** Id del proveedor que dio las respuestas. */
  private final String providerId;
  /** Respuesta por huella SHA-256 del candidato. */
  private final Map<String, ClassificationResult> byHash;

  /** @param providerParam id del proveedor
   * @param byHashParam respuestas por huella */
  private ReplayAnswers(String providerParam, Map<String, ClassificationResult> byHashParam) {
    this.providerId = providerParam;
    this.byHash = Map.copyOf(byHashParam);
  }

  /** @param provider id del proveedor, también nombre del archivo {@code .jsonl}
   * @return sus respuestas grabadas
   * @throws IllegalStateException si el archivo falta, está vacío o es inválido */
  public static ReplayAnswers load(String provider) {
    String resource = RESOURCE_DIR + provider + ".jsonl";
    ClassPathResource file = new ClassPathResource(resource);
    if (!file.exists()) {
      throw new IllegalStateException("Falta el archivo de respuestas grabadas: " + resource);
    }
    try (InputStream in = file.getInputStream()) {
      return parse(provider, in);
    } catch (IOException e) {
      throw new UncheckedIOException("No se pudo leer " + resource, e);
    }
  }

  /** @param provider id del proveedor
   * @param in líneas JSON con {@code hash, score, flagged, category}
   * @return sus respuestas grabadas
   * @throws IOException si no se puede leer el flujo
   * @throws IllegalStateException si está vacío, una línea es inválida o una
   *     huella aparece dos veces con respuestas distintas */
  static ReplayAnswers parse(String provider, InputStream in) throws IOException {
    Map<String, ClassificationResult> answers = new HashMap<>();
    try (BufferedReader reader =
        new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
      String line = reader.readLine();
      int number = 1;
      while (line != null) {
        if (!line.isBlank()) {
          addLine(provider, number, JSON.readTree(line), answers);
        }
        line = reader.readLine();
        number++;
      }
    }
    if (answers.isEmpty()) {
      throw new IllegalStateException("El archivo de respuestas grabadas de " + provider + " está vacío");
    }
    return new ReplayAnswers(provider, answers);
  }

  /** @param provider id del proveedor
   * @param number número de línea, para el mensaje de error
   * @param node línea ya leída
   * @param answers donde se acumulan las respuestas */
  private static void addLine(
      String provider, int number, JsonNode node, Map<String, ClassificationResult> answers) {
    String hash = node.path("hash").asText("");
    if (!ContentHash.isSha256(hash)
        || !node.path("score").isNumber()
        || !node.path("flagged").isBoolean()
        || !node.path("category").isTextual()) {
      throw new IllegalStateException(
          "Línea " + number + " inválida en las respuestas grabadas de " + provider);
    }
    ClassificationResult answer =
        new ClassificationResult(
            node.get("score").asDouble(),
            node.get("flagged").asBoolean(),
            node.get("category").asText(),
            provider);
    ClassificationResult previous = answers.putIfAbsent(hash, answer);
    if (previous != null && !previous.equals(answer)) {
      throw new IllegalStateException(
          "Huella repetida con respuestas distintas en las grabadas de " + provider + ": línea " + number);
    }
  }

  /** @return id del proveedor que dio las respuestas */
  public String provider() {
    return providerId;
  }

  /** @return cantidad de textos con respuesta grabada */
  public int size() {
    return byHash.size();
  }

  /** @param hash huella SHA-256 del candidato
   * @return su respuesta grabada, o vacío si ese texto nunca se grabó */
  public Optional<ClassificationResult> findByHash(String hash) {
    return Optional.ofNullable(byHash.get(hash));
  }

  /** @param candidate texto del candidato
   * @return su respuesta grabada, o vacío si ese texto nunca se grabó */
  public Optional<ClassificationResult> find(String candidate) {
    return findByHash(ContentHash.sha256(candidate));
  }
}
