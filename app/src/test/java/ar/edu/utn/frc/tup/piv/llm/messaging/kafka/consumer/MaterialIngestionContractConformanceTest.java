package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentUploadValidator;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialIndexingFailureReason;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportedMediaTypes;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.MaterialIndexedPayload;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.MaterialIndexingFailedPayload;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/**
 * Conformidad automática del código con el contrato de ingesta llm-service ↔ courses-service
 * ({@code llm-service-courses-service-material-ingestion.asyncapi.yaml}).
 *
 * <p>Cada afirmación sale del YAML del contrato y se compara contra el código o la configuración: si el
 * contrato y el código se desincronizan, el CI falla aunque los tests funcionales sigan verdes.
 */
class MaterialIngestionContractConformanceTest {

  /** Propiedad del envelope/payload: un nombre en camelCase es una violación del contrato. */
  private static final Pattern CAMEL_CASE = Pattern.compile(".*[a-z][A-Z].*");

  private static final Path CONTRACT = findContract();
  private static final ObjectMapper JSON = new ObjectMapper();

  @Test
  void resultOperationsAreImplemented() throws IOException {
    Map<?, ?> operations = map(readContract().get("operations"));

    assertThat(status(operations, "publishMaterialIndexed")).isEqualTo("implemented");
    assertThat(status(operations, "publishMaterialIndexingFailed")).isEqualTo("implemented");
    assertThat(status(operations, "consumeCourseMaterialPublished")).isEqualTo("implemented");
    assertThat(status(operations, "consumeCourseMaterialRetired")).isEqualTo("implemented");
  }

  @Test
  void resultPayloadsMatchTheWireRecords() throws IOException {
    Map<?, ?> document = readContract();

    assertThat(payloadNames(document, "MaterialIndexedEvent"))
        .containsExactlyInAnyOrderElementsOf(
            wireNames(new MaterialIndexedPayload("m-1", 1, UUID.randomUUID(), 1)));
    assertThat(payloadNames(document, "MaterialIndexingFailedEvent"))
        .containsExactlyInAnyOrderElementsOf(
            wireNames(
                new MaterialIndexingFailedPayload(
                    "m-1", 1, UUID.randomUUID(), MaterialIndexingFailureReason.OBJECT_NOT_FOUND)));
  }

  @Test
  void failureReasonsMatchTheContractEnum() throws IOException {
    Map<?, ?> failureReason =
        map(payloadProperties(readContract(), "MaterialIndexingFailedEvent").get("failure_reason"));
    Set<String> contractCodes = new LinkedHashSet<>(list(failureReason.get("enum")).stream()
        .map(String::valueOf).toList());

    Set<String> codeValues = new LinkedHashSet<>();
    for (MaterialIndexingFailureReason reason : MaterialIndexingFailureReason.values()) {
      codeValues.add(reason.name());
    }

    assertThat(codeValues).containsExactlyInAnyOrderElementsOf(contractCodes);
  }

  @Test
  void declaredSizeLimitMatchesTheContractAndTheCode() throws IOException {
    Map<?, ?> sizeBytes =
        map(payloadProperties(readContract(), "CourseMaterialPublishedEvent").get("size_bytes"));

    assertThat(((Number) sizeBytes.get("maximum")).longValue())
        .isEqualTo(DocumentUploadValidator.MATERIAL_CONTRACT_MAX_BYTES);
  }

  @Test
  void mediaTypeEnumMatchesTheSupportedMediaTypes() throws IOException {
    Map<?, ?> mediaType =
        map(payloadProperties(readContract(), "CourseMaterialPublishedEvent").get("media_type"));

    assertThat(mediaType.get("const")).as("media_type ya no es const").isNull();
    assertThat(list(mediaType.get("enum")).stream().map(String::valueOf).toList())
        .containsExactlyInAnyOrderElementsOf(SupportedMediaTypes.ALL);
  }

  @Test
  void sourceTypeIsOptionalAndDefaultsToFile() throws IOException {
    Map<?, ?> document = readContract();
    Map<?, ?> sourceType =
        map(payloadProperties(document, "CourseMaterialPublishedEvent").get("source_type"));

    assertThat(list(sourceType.get("enum")).stream().map(String::valueOf).toList())
        .containsExactly("FILE", "LINK", "VIDEO", "REPOSITORY", "SECTION");
    assertThat(sourceType.get("default")).isEqualTo("FILE");
    assertThat(list(payload(document, "CourseMaterialPublishedEvent").get("required")).stream()
            .map(String::valueOf).toList())
        .doesNotContain("source_type", "media_type", "object");
  }

  @Test
  void repositoryContractRequiresCommitShaAndDeprecatesUnitTopic() throws IOException {
    Map<?, ?> document = readContract();
    Map<?, ?> properties =
        map(payloadProperties(document, "CourseMaterialPublishedEvent"));
    Map<?, ?> repository = map(properties.get("repository"));

    assertThat(list(repository.get("required")).stream().map(String::valueOf).toList())
        .contains("provider", "owner", "repo", "ref", "commit_sha");
    assertThat(map(properties.get("unit")).get("deprecated")).isEqualTo(true);
    assertThat(map(properties.get("topic")).get("deprecated")).isEqualTo(true);
    assertThat(properties.containsKey("supersedes_version")).isFalse();
    assertThat(map(schema(document, "CourseMaterialPublishedEvent").get("x-source-types"))
        .get("REPOSITORY")).isEqualTo("implemented");
  }

  @Test
  void repositoryIsForbiddenOutsideRepositorySourceType() throws IOException {
    List<?> allOf =
        list(payload(readContract(), "CourseMaterialPublishedEvent").get("allOf"));

    assertThat(forbidsRepository(allOf, "FILE")).isTrue();
    assertThat(forbidsRepository(allOf, "LINK")).isTrue();
    assertThat(forbidsRepository(allOf, "VIDEO")).isTrue();
    assertThat(defaultFileForbidsRepository(allOf)).isTrue();
  }

  private static boolean forbidsRepository(List<?> allOf, String sourceType) {
    for (Object item : allOf) {
      Map<?, ?> entry = map(item);
      Map<?, ?> source =
          map(map(map(entry.get("if")).get("properties")).get("source_type"));
      boolean matches = "FILE".equals(sourceType)
          ? "FILE".equals(source.get("const"))
          : list(source.get("enum")).contains(sourceType);
      if (matches && thenForbidsRepository(entry)) {
        return true;
      }
    }
    return false;
  }

  private static boolean defaultFileForbidsRepository(List<?> allOf) {
    for (Object item : allOf) {
      Map<?, ?> entry = map(item);
      Map<?, ?> not = map(map(entry.get("if")).get("not"));
      if (list(not.get("required")).contains("source_type") && thenForbidsRepository(entry)) {
        return true;
      }
    }
    return false;
  }

  private static boolean thenForbidsRepository(Map<?, ?> entry) {
    Map<?, ?> not = map(map(entry.get("then")).get("not"));
    for (Object any : list(not.get("anyOf"))) {
      if (list(map(any).get("required")).contains("repository")) {
        return true;
      }
    }
    return false;
  }

  @Test
  void messageKeysAreCanonical() throws IOException {
    Map<?, ?> operations = map(readContract().get("operations"));

    assertThat(messageKey(operations, "consumeCourseMaterialPublished")).isEqualTo("course_cohort_id");
    assertThat(messageKey(operations, "consumeCourseMaterialRetired")).isEqualTo("course_cohort_id");
    assertThat(messageKey(operations, "publishMaterialIndexed")).isEqualTo("material_id");
    assertThat(messageKey(operations, "publishMaterialIndexingFailed")).isEqualTo("material_id");
  }

  @Test
  void payloadPropertiesAreSnakeCase() throws IOException {
    Map<?, ?> document = readContract();
    for (String schema :
        List.of(
            "CourseMaterialPublishedEvent",
            "CourseMaterialRetiredEvent",
            "MaterialIndexedEvent",
            "MaterialIndexingFailedEvent")) {
      for (String name : payloadNames(document, schema)) {
        assertThat(CAMEL_CASE.matcher(name).matches())
            .as("%s.payload.%s debe estar en snake_case", schema, name)
            .isFalse();
      }
    }
  }

  private static Set<String> wireNames(Object payload) {
    JsonNode json = JSON.valueToTree(payload);
    Set<String> names = new LinkedHashSet<>();
    json.fieldNames().forEachRemaining(names::add);
    return names;
  }

  private static Set<String> payloadNames(Map<?, ?> document, String schemaName) {
    return new LinkedHashSet<>(payloadProperties(document, schemaName).keySet().stream()
        .map(String::valueOf).toList());
  }

  private static Map<?, ?> payloadProperties(Map<?, ?> document, String schemaName) {
    return map(payload(document, schemaName).get("properties"));
  }

  private static Map<?, ?> payload(Map<?, ?> document, String schemaName) {
    Map<?, ?> schema = schema(document, schemaName);
    List<?> allOf = list(schema.get("allOf"));
    return map(map(map(allOf.get(1)).get("properties")).get("payload"));
  }

  private static Map<?, ?> schema(Map<?, ?> document, String schemaName) {
    return map(map(map(document.get("components")).get("schemas")).get(schemaName));
  }

  private static String status(Map<?, ?> operations, String operation) {
    return String.valueOf(map(operations.get(operation)).get("x-implementation-status"));
  }

  private static String messageKey(Map<?, ?> operations, String operation) {
    return String.valueOf(map(operations.get(operation)).get("x-message-key"));
  }

  private static Map<?, ?> readContract() throws IOException {
    return map(new Yaml().load(Files.readString(CONTRACT)));
  }

  private static Path findContract() {
    for (Path directory = Path.of("").toAbsolutePath(); directory != null;
        directory = directory.getParent()) {
      Path candidate =
          directory
              .resolve("docs")
              .resolve("contracts")
              .resolve("equipos")
              .resolve("llm-service-courses-service-material-ingestion.asyncapi.yaml");
      if (Files.exists(candidate)) {
        return candidate;
      }
    }
    throw new IllegalStateException("No se encontró el contrato de ingesta de material");
  }

  @SuppressWarnings("unchecked")
  private static Map<?, ?> map(Object value) {
    return value instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of();
  }

  private static List<?> list(Object value) {
    return value instanceof List<?> list ? list : new ArrayList<>();
  }
}
