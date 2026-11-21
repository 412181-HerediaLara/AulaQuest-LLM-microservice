package ar.edu.utn.frc.tup.piv.llm.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/** Fixtures completos y schemas públicos de créditos, sin una segunda definición contractual. */
class CreditOpenApiContractTest {
  private static final String CONTRACT = "docs/contracts/llm-service.openapi.yaml";
  private static final ObjectMapper JSON = new ObjectMapper().findAndRegisterModules();

  @Test
  void allSixReadRoutesAndPublishedExamplesResolveAgainstTheRealOpenApi() throws Exception {
    Path root = root();
    JsonNode document = JSON.valueToTree(new Yaml().load(Files.readString(root.resolve(CONTRACT))));
    var paths = document.path("paths");
    for (String route : List.of("/me/ai-consumption", "/me/ai-consumption/history", "/admin/consumption/credit-policy",
        "/admin/consumption/credits", "/admin/consumption/credits/history", "/admin/consumption/calls",
        "/admin/consumption/credits/platform",
        "/courses/{course_cohort_id}/ai-consumption/credits", "/courses/{course_cohort_id}/ai-consumption/credits/students",
        "/courses/{course_cohort_id}/ai-consumption/credits/students/{student_id}",
        "/courses/{course_cohort_id}/ai-consumption/credits/history")) {
      assertThat(paths.path(route).has("get")).as(route).isTrue();
      assertThat(paths.path(route).has("post")).as("read-only " + route).isFalse();
    }
    var schemas = document.path("components").path("schemas");
    var examples = Map.ofEntries(Map.entry("student-summary", "StudentCreditSummary"),
        Map.entry("admin-summary", "AdminCreditSummary"), Map.entry("admin-platform-summary", "PlatformCreditSummary"),
        Map.entry("student-history", "StudentCreditHistory"),
        Map.entry("student-reservations", "StudentCreditHistory"), Map.entry("admin-history", "AdminCreditHistory"),
        Map.entry("admin-policy", "AdminCreditPolicy"), Map.entry("admin-calls", "CreditPhysicalCallPage"),
        Map.entry("professor-summary", "ProfessorCreditSummary"), Map.entry("professor-student", "ProfessorCreditStudent"),
        Map.entry("professor-students", "ProfessorCreditStudentPage"), Map.entry("professor-history", "ProfessorCreditHistory"),
        Map.entry("professor-reservations", "ProfessorCreditHistory"));
    for (var example : examples.entrySet()) {
      JsonNode value = JSON.readTree(Files.readString(root.resolve("docs/contracts/examples/creditos/" + example.getKey() + ".json")));
      matches(value, schemas.path(example.getValue()), schemas, example.getKey());
      assertThat(value.path("policy").path("version").asText(value.path("version").asText())).isEqualTo("CREDITS_V1");
      if (example.getKey().startsWith("student-")) {
        assertThat(value.toString()).doesNotContain("usd", "actor_id", "source_unit", "student_id");
      }
    }
  }

  @Test
  void teacherMovementSourcePublished4115HasTheSameOptionalTypeAsStudentHistory() throws Exception {
    JsonNode document = JSON.valueToTree(new Yaml().load(Files.readString(root().resolve(CONTRACT))));
    var info = document.path("info");
    assertThat(info.path("version").asText()).isEqualTo("4.115.0");
    assertThat(info.path("description").asText()).contains("## Cambios de la 4.115.0");
    var schemas = document.path("components").path("schemas");
    var source = schemas.path("CreditMovementSource");
    assertThat(source.isObject()).isTrue();
    assertThat(source.path("oneOf")).hasSize(2);
    assertThat(source.path("oneOf").path(0)).isEqualTo(JSON.valueToTree(
        Map.of("type", "string", "enum", List.of("INITIAL", "PROFESSOR", "ADMIN", "MARKET"))));
    assertThat(source.path("oneOf").path(1)).isEqualTo(JSON.valueToTree(Map.of("type", "null")));
    for (String movement : List.of("ProfessorCreditMovement", "StudentCreditMovement")) {
      var schema = schemas.path(movement);
      assertThat(schema.path("properties").path("source").path("$ref").asText())
          .isEqualTo("#/components/schemas/CreditMovementSource");
      assertThat(schema.path("required")).extracting(JsonNode::asText).doesNotContain("source");
    }
  }

  @Test
  void creditWriteRoutesDeclareDistinctMethodsAndNoUsdFields() throws Exception {
    JsonNode document = JSON.valueToTree(new Yaml().load(Files.readString(root().resolve(CONTRACT))));
    var paths = document.path("paths");
    var schemas = document.path("components").path("schemas");
    assertThat(paths.path("/courses/{course_cohort_id}/ai-budget/students/{student_id}/credit-allocation")
        .has("put")).isTrue();
    assertThat(paths.path("/courses/{course_cohort_id}/ai-budget/students/bulk/credit-allocation")
        .has("post")).isTrue();
    assertThat(paths.path("/courses/{course_cohort_id}/ai-budget/students/{student_id}/top-ups/credits")
        .has("post")).isTrue();
    assertThat(paths.path("/courses/{course_cohort_id}/ai-budget/credits").has("get")).isTrue();
    assertThat(paths.path("/courses/{course_cohort_id}/ai-budget/students/bulk/top-ups/credits")
        .has("post")).isTrue();
    for (String schema : List.of("CreditAllocationInput", "CreditBulkAllocationInput", "CreditTopUpInput",
        "CreditAssignmentResult", "CreditBulkAssignmentResult", "CreditTopUpResult", "CreditCoursePoolResult",
        "CreditBulkTopUpInput", "CreditBulkTopUpResult")) {
      assertThat(schemas.has(schema)).as(schema).isTrue();
      assertThat(schemas.path(schema).toString()).doesNotContain("amount_usd", "allocated_usd", "delta_usd");
    }
    assertThat(paths.path("/courses/{course_cohort_id}/ai-budget/students/{student_id}/credits")
        .has("get")).isTrue();
  }

  private static void matches(JsonNode value, JsonNode schema, JsonNode schemas, String location) {
    assertThat(schema.isMissingNode()).as(location + " schema").isFalse();
    if (schema.has("$ref")) {
      String ref = schema.path("$ref").asText();
      matches(value, schemas.path(ref.substring(ref.lastIndexOf('/') + 1)), schemas, location);
      return;
    }
    if (schema.has("oneOf")) {
      if (value.isNull()) {
        assertThat(schema.path("oneOf").toString()).contains("null");
      } else {
        matches(value, schema.path("oneOf").get(0), schemas, location);
      }
      return;
    }
    for (JsonNode required : schema.path("required")) {
      assertThat(value.has(required.asText())).as(location + "." + required.asText()).isTrue();
    }
    if (schema.has("enum")) {
      assertThat(schema.path("enum")).as(location).contains(value);
    }
    if (schema.has("const")) {
      assertThat(value).as(location).isEqualTo(schema.path("const"));
    }
    if (schema.has("pattern")) {
      assertThat(value.asText()).as(location).matches(schema.path("pattern").asText());
    }
    for (JsonNode part : schema.path("allOf")) {
      matches(value, part, schemas, location);
    }
    if (value.isObject()) {
      value.fields().forEachRemaining(field -> {
        JsonNode property = schema.path("properties").path(field.getKey());
        if (schema.path("additionalProperties").isBoolean() && !schema.path("additionalProperties").asBoolean()) {
          assertThat(property.isMissingNode()).as(location + "." + field.getKey() + " is declared").isFalse();
        }
        if (!property.isMissingNode()) {
          matches(field.getValue(), property, schemas, location + "." + field.getKey());
        }
      });
    } else if (value.isArray()) {
      value.forEach(item -> matches(item, schema.path("items"), schemas, location + "[]"));
    }
  }

  private static Path root() {
    for (Path directory = Path.of("").toAbsolutePath(); directory != null; directory = directory.getParent()) {
      if (Files.isRegularFile(directory.resolve(CONTRACT))) {
        return directory;
      }
    }
    throw new IllegalStateException("No se encontró el contrato versionado");
  }
}
