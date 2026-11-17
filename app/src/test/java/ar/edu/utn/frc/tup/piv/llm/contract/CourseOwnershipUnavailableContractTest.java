package ar.edu.utn.frc.tup.piv.llm.contract;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/**
 * El contrato declara el 503 de la guarda de organización (OpenAPI 4.33.0): cuando Cursos no puede
 * verificar una cohorte todavía no registrada, la respuesta es 503 con {@code Retry-After}, no el
 * 404 uniforme. Tema 04 reintenta los 5xx y toma el 404 como definitivo, así que quitar el 503 del
 * contrato o su cabecera rompería ese acuerdo sin que falle ningún otro test.
 */
class CourseOwnershipUnavailableContractTest {

  private static final String OPENAPI = "docs/contracts/llm-service.openapi.yaml";
  private static final String CORRECTIONS = "/v1/courses/{courseCohortId}/open-answer-corrections";
  private static final String UNAVAILABLE_REF = "#/components/responses/CourseOwnershipUnavailable";
  /** Estas APIs resuelven la pertenencia desde llm.course_organizations, no mediante la guarda de Cursos. */
  private static final String COURSE_POLICY_PATH = "/function-policies/";
  /** Cohorte en el path, como la reconoce {@code CourseOrganizationGateFilter}. */
  private static final Pattern COURSE_IN_PATH = Pattern.compile("/(?:course-cohorts|courses)/\\{");
  private static final Set<String> HTTP_METHODS =
      Set.of("get", "post", "put", "patch", "delete", "head", "options");

  private static Map<String, Object> document;

  @BeforeAll
  static void loadContract() throws IOException {
    try (InputStream in = Files.newInputStream(repoRoot().resolve(OPENAPI))) {
      document = new Yaml().load(in);
    }
  }

  @Test
  void theCorrectorDeclaresTheReusable503() {
    Map<String, Object> responses = map(map(map(map(document, "paths"), CORRECTIONS), "post"),
        "responses");

    assertThat(map(responses, "503")).containsEntry("$ref", UNAVAILABLE_REF);
    assertThat(responses).containsKeys("404", "409", "422");
  }

  @Test
  void everyOperationWithACohortInThePathDeclaresA503() {
    List<String> missing = new ArrayList<>();
    map(document, "paths").forEach((path, item) -> {
      if (!COURSE_IN_PATH.matcher(path).find() || path.startsWith("/public")
          || path.startsWith(COURSE_POLICY_PATH)) {
        return;
      }
      asMap(item).forEach((method, operation) -> {
        if (HTTP_METHODS.contains(method) && !map(asMap(operation), "responses").containsKey("503")) {
          missing.add(method.toUpperCase(Locale.ROOT) + " " + path);
        }
      });
    });

    assertThat(missing).as("operaciones con cohorte sin 503 de la guarda").isEmpty();
  }

  @Test
  void the503CarriesRetryAfterAndTheDependencyCodes() {
    Map<String, Object> response = map(map(map(document, "components"), "responses"),
        "CourseOwnershipUnavailable");
    Map<String, Object> schema = map(map(map(response, "content"), "application/problem+json"),
        "schema");
    Map<String, Object> properties = map(schema, "properties");

    assertThat(map(response, "headers")).containsKey("Retry-After");
    assertThat(map(properties, "status")).containsEntry("enum", List.of(503));
    assertThat(map(properties, "code")).containsEntry("enum", List.of("SERVICE_UNAVAILABLE"));
    assertThat(map(properties, "error")).containsEntry("enum", List.of("dependency_unavailable"));
    assertThat(properties).containsKeys("retry_after", "request_id", "params");
  }

  @Test
  void the404NoLongerCoversCoursesOutages() {
    Map<String, Object> notFound = map(map(map(map(map(document, "paths"), CORRECTIONS), "post"),
        "responses"), "404");

    assertThat((String) notFound.get("description")).contains("no cubre las fallas de Cursos");
  }

  private static Map<String, Object> map(Map<String, Object> parent, String key) {
    Object value = parent.get(key);
    assertThat(value).as("falta '%s' en el contrato", key).isInstanceOf(Map.class);
    return asMap(value);
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> asMap(Object value) {
    return (Map<String, Object>) value;
  }

  private static Path repoRoot() {
    for (Path dir = Path.of("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
      if (Files.exists(dir.resolve(OPENAPI))) {
        return dir;
      }
    }
    throw new IllegalStateException("No se encontró la raíz del repo");
  }
}
