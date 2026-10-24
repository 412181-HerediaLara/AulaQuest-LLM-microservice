package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag.github;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.RepositoryExtractionException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RepositoryRef;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Base64;
import java.util.Deque;

/** Cliente HTTP mínimo de la API REST de GitHub. Aísla status, token y JSON. */
final class GitHubApiClient {

  /** Prefijo de los recursos de repositorio. */
  private static final String REPOS_PATH = "/repos/";

  /** Cantidad de caracteres de un SHA-1 de Git. */
  private static final int GIT_SHA_LENGTH = 40;

  /** Primer status 2xx. */
  private static final int SUCCESS_MIN = 200;

  /** Primer status fuera de 2xx. */
  private static final int SUCCESS_MAX = 300;

  /** Status para una petición que el proveedor no puede procesar. */
  private static final int UNPROCESSABLE_ENTITY = 422;

  /** Status de recurso prohibido; puede ser rate limit. */
  private static final int FORBIDDEN = 403;

  /** Status de rate limit explícito. */
  private static final int TOO_MANY_REQUESTS = 429;

  /** Header con el cupo restante de la API. */
  private static final String RATE_LIMIT_REMAINING = "x-ratelimit-remaining";

  /** Header con la espera sugerida por el proveedor. */
  private static final String RETRY_AFTER = "retry-after";

  /** Tope de subárboles que se recorren cuando el árbol recursivo viene truncado. */
  private static final int MAX_TREE_REQUESTS = 1_000;

  /** Tipo de entrada de un blob en el árbol de Git. */
  private static final String BLOB_TYPE = "blob";

  /** Tipo de entrada de un subárbol en el árbol de Git. */
  private static final String TREE_TYPE = "tree";

  /** Cliente HTTP sin estado compartido. */
  private final HttpClient http;

  /** Configuración del origen. */
  private final RepositoryProperties properties;

  /** JSON de la API. */
  private final ObjectMapper json;

  /** @param propertiesParam configuración del origen
   * @param jsonParam mapeador JSON */
  GitHubApiClient(RepositoryProperties propertiesParam, ObjectMapper jsonParam) {
    this.properties = propertiesParam;
    this.json = jsonParam;
    this.http = HttpClient.newBuilder()
        .connectTimeout(propertiesParam.effectiveTimeout())
        .build();
  }

  /** @param ref repositorio
   * @return metadata del repositorio, incluida su licencia */
  JsonNode repository(RepositoryRef ref) {
    return get(REPOS_PATH + ref.owner() + "/" + ref.repo());
  }

  /** @param ref repositorio con la rama, tag o SHA pedido
   * @return el commit SHA resuelto */
  String resolveCommit(RepositoryRef ref) {
    if (ref.ref().matches("[0-9a-fA-F]{" + GIT_SHA_LENGTH + "}")) {
      return ref.ref().toLowerCase(java.util.Locale.ROOT);
    }
    JsonNode commit =
        get(REPOS_PATH + ref.owner() + "/" + ref.repo() + "/commits/" + encode(ref.ref()));
    return commit.path("sha").asText();
  }

  /** @param ref repositorio
   * @param commit revisión resuelta
   * @return el árbol completo de Git; si el recursivo viene truncado, lo arma
   *     recorriendo los subárboles */
  JsonNode tree(RepositoryRef ref, String commit) {
    JsonNode tree = get(REPOS_PATH + ref.owner() + "/" + ref.repo() + "/git/trees/" + commit
        + "?recursive=1");
    return tree.path("truncated").asBoolean(false) ? completeTree(ref, commit) : tree;
  }

  /** @param ref repositorio
   * @param commit revisión resuelta
   * @return el árbol aplanado con todos los blobs */
  private JsonNode completeTree(RepositoryRef ref, String commit) {
    JsonNode root = get(REPOS_PATH + ref.owner() + "/" + ref.repo() + "/git/trees/" + commit);
    ArrayNode blobs = json.createArrayNode();
    Deque<String> pending = new ArrayDeque<>();
    collect(root, blobs, pending);
    int requests = 0;
    while (!pending.isEmpty()) {
      requests++;
      if (requests > MAX_TREE_REQUESTS) {
        throw new RepositoryExtractionException(ref.owner() + "/" + ref.repo(),
            UNPROCESSABLE_ENTITY);
      }
      JsonNode subtree = get(
          REPOS_PATH + ref.owner() + "/" + ref.repo() + "/git/trees/" + pending.pop());
      collect(subtree, blobs, pending);
    }
    ObjectNode complete = json.createObjectNode();
    complete.put("truncated", false);
    complete.set("tree", blobs);
    return complete;
  }

  /** @param tree nodo de árbol
   * @param blobs acumulador de blobs
   * @param pending subárboles pendientes */
  private static void collect(JsonNode tree, ArrayNode blobs, Deque<String> pending) {
    for (JsonNode node : tree.path("tree")) {
      String type = node.path("type").asText();
      if (BLOB_TYPE.equals(type)) {
        blobs.add(node);
      } else if (TREE_TYPE.equals(type)) {
        pending.add(node.path("sha").asText());
      }
    }
  }

  /** @param ref repositorio
   * @param commit revisión resuelta
   * @param path ruta del archivo
   * @param blobSha SHA del blob, para el fallback de archivos grandes
   * @return el contenido decodificado */
  byte[] contents(RepositoryRef ref, String commit, String path, String blobSha) {
    JsonNode content = get(
        REPOS_PATH + ref.owner() + "/" + ref.repo() + "/contents/" + encodePath(path)
            + "?ref=" + commit);
    String payload = content.path("content").asText("");
    if (payload.isBlank() && blobSha != null && !blobSha.isBlank()) {
      JsonNode blob = get(
          REPOS_PATH + ref.owner() + "/" + ref.repo() + "/git/blobs/" + blobSha);
      payload = blob.path("content").asText("");
    }
    try {
      return Base64.getMimeDecoder().decode(payload);
    } catch (IllegalArgumentException invalid) {
      throw new RepositoryExtractionException(ref.owner() + "/" + ref.repo(),
          UNPROCESSABLE_ENTITY, invalid);
    }
  }

  /** @param path ruta relativa a la API
   * @return el JSON de la respuesta
   * @throws RepositoryExtractionException si el status no es 2xx */
  private JsonNode get(String path) {
    URI uri = URI.create(properties.normalizedBaseUrl() + path);
    HttpRequest.Builder request = HttpRequest.newBuilder(uri)
        .timeout(properties.effectiveTimeout())
        .header("Accept", "application/vnd.github+json")
        .header("User-Agent", "llm-service-rag")
        .GET();
    if (properties.hasToken()) {
      request.header("Authorization", "Bearer " + properties.token());
    }
    try {
      HttpResponse<String> response =
          http.send(request.build(), HttpResponse.BodyHandlers.ofString());
      if (response.statusCode() < SUCCESS_MIN || response.statusCode() >= SUCCESS_MAX) {
        throw new RepositoryExtractionException(
            uri.getPath(), effectiveStatus(response));
      }
      return json.readTree(response.body());
    } catch (IOException failure) {
      throw new RepositoryExtractionException(uri.getPath(), 0, failure);
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw new RepositoryExtractionException(uri.getPath(), 0, interrupted);
    }
  }

  /** @param response respuesta no exitosa
   * @return 429 si el 403 es un rate limit; el status original si no */
  private static int effectiveStatus(HttpResponse<String> response) {
    if (response.statusCode() != FORBIDDEN) {
      return response.statusCode();
    }
    String remaining = response.headers().firstValue(RATE_LIMIT_REMAINING).orElse("");
    String retryAfter = response.headers().firstValue(RETRY_AFTER).orElse("");
    return "0".equals(remaining) || !retryAfter.isBlank()
        ? TOO_MANY_REQUESTS : response.statusCode();
  }

  /** @param value valor a codificar
   * @return el valor URL-encoded con espacios como {@code %20} */
  private static String encode(String value) {
    return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
  }

  /** @param path ruta a codificar por segmentos
   * @return la ruta con cada segmento URL-encoded */
  private static String encodePath(String path) {
    StringBuilder encoded = new StringBuilder();
    for (String segment : path.split("/")) {
      if (!encoded.isEmpty()) {
        encoded.append('/');
      }
      encoded.append(encode(segment));
    }
    return encoded.toString();
  }
}
