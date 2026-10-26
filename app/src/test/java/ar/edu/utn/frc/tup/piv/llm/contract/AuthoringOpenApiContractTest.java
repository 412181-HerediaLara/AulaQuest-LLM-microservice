package ar.edu.utn.frc.tup.piv.llm.contract;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/**
 * Pins the authoring and course-model OpenAPI details the runtime exposes:
 * the {@code AUTHORING} enum, correlation headers, the authoring GETs'
 * {@code 400} body, and the configurable trusted-service description of the
 * POST. Parses the published contract so a schema rejecting it fails here.
 */
class AuthoringOpenApiContractTest {

  private static final String OPENAPI = "docs/contracts/llm-service.openapi.yaml";
  private static final String REQUESTS_PATH =
      "/v1/courses/{courseCohortId}/practical-change-set-requests";
  private static final String STATUS_PATH = REQUESTS_PATH + "/{requestId}";
  private static final String CHANGE_SET_PATH = STATUS_PATH + "/change-set";
  private static final String MODEL_ASSIGNMENTS_PATH = "/courses/{courseId}/model-assignments";
  private static final String HEADER = "header";

  @Test
  void courseModelAndProviderUsageEnumsAcceptAuthoring() throws IOException {
    Map<String, Object> schemas = schemas();

    assertThat(enumValues(schemas, "CourseModelAssignment", "function"))
        .as("CourseModelAssignment.function must accept every assignable course function")
        .contains("AUTHORING", "PRACTICAL_GRADER");
    assertThat(enumValues(schemas, "ProviderCredentialUsage", "function"))
        .as("usage.function must match the functions the provider repository returns")
        .contains("AUTHORING", "PRACTICAL_GRADER");
    assertThat(String.valueOf(operation(MODEL_ASSIGNMENTS_PATH, "get").get("summary")))
        .as("the course assignment summary must list every course function")
        .contains("AUTHORING");
  }

  @Test
  void authoringGetsRequireCorrelationHeadersAndDocumentValidationError() throws IOException {
    for (String path : List.of(STATUS_PATH, CHANGE_SET_PATH)) {
      Map<String, Object> operation = operation(path, "get");
      Map<String, Object> headers = headerParameters(operation);

      assertRequiredHeader(headers, "X-Request-Id", path);
      assertRequiredHeader(headers, "traceparent", path);

      Map<String, Object> responses = map(operation.get("responses"));
      assertThat(responses).as("%s must document the 400 the controller returns", path)
          .containsKey("400");
      Map<String, Object> problem =
          map(map(map(responses.get("400")).get("content")).get("application/problem+json"));
      assertThat(map(problem.get("schema")).get("$ref"))
          .as("%s 400 must use AuthoringProblem like the POST", path)
          .isEqualTo("#/components/schemas/AuthoringProblem");
    }
  }

  @Test
  void authoringPostDescribesConfigurableTrustedServiceWithPracticalDefault() throws IOException {
    String description = String.valueOf(operation(REQUESTS_PATH, "post").get("description"));

    assertThat(description)
        .contains("llm.authoring.trusted-service", "practical-challenge-service");
  }

  private static void assertRequiredHeader(
      Map<String, Object> headers, String name, String path) {
    Map<String, Object> header = map(headers.get(name));
    assertThat(header).as("%s must declare the %s header", path, name).isNotNull();
    assertThat(header.get("in")).isEqualTo(HEADER);
    assertThat(header.get("required")).isEqualTo(Boolean.TRUE);
  }

  private static Map<String, Object> headerParameters(Map<String, Object> operation) {
    Map<String, Object> headers = new LinkedHashMap<>();
    if (operation.get("parameters") instanceof List<?> parameters) {
      for (Object item : parameters) {
        if (item instanceof Map<?, ?> entry
            && HEADER.equals(entry.get("in"))
            && entry.get("name") instanceof String name) {
          headers.put(name, map(entry));
        }
      }
    }
    return headers;
  }

  private static List<String> enumValues(
      Map<String, Object> schemas, String schema, String property) {
    Object raw = map(map(schemas.get(schema)).get("properties")).get(property);
    Object values = map(raw).get("enum");
    assertThat(values).as("%s.%s enum", schema, property).isInstanceOf(List.class);
    return ((List<?>) values).stream().map(String::valueOf).toList();
  }

  private static Map<String, Object> operation(String path, String method) throws IOException {
    Map<String, Object> paths = map(document().get("paths"));
    return map(map(paths.get(path)).get(method));
  }

  private static Map<String, Object> schemas() throws IOException {
    return map(map(document().get("components")).get("schemas"));
  }

  private static Map<String, Object> document() throws IOException {
    try (InputStream in = Files.newInputStream(repoRoot().resolve(OPENAPI))) {
      return map(new Yaml().load(in));
    }
  }

  /**
   * Walks up from the working directory to the repo root (from root or
   * {@code app/}).
   */
  private static Path repoRoot() {
    for (Path directory = Path.of("").toAbsolutePath(); directory != null;
        directory = directory.getParent()) {
      if (Files.exists(directory.resolve(OPENAPI))) {
        return directory;
      }
    }
    throw new IllegalStateException(
        "Could not find the repository root from " + Path.of("").toAbsolutePath());
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> map(Object value) {
    return (Map<String, Object>) value;
  }
}
