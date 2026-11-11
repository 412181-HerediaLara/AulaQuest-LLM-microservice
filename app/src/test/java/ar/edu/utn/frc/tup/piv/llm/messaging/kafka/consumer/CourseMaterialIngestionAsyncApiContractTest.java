package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportedMediaTypes;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/** Keeps the Courses-to-LLM wire names aligned with the canonical ingestion listener. */
class CourseMaterialIngestionAsyncApiContractTest {

  private static final Path CONTRACT = findContract();
  private static final Path PRIMARY_CONTRACT = findPrimaryContract();

  @Test
  void canonicalMaterialPayloadsDeclareSnakeCaseProperties() throws IOException {
    Map<?, ?> document = readContract();

    assertThat(propertyNames(payloadProperties(document, "CourseMaterialPublishedEvent")))
        .contains(
            "material_id",
            "content_hash",
            "size_bytes",
            "media_type",
            "file_name",
            "course_cohort_id",
            "published_at",
            "course_section_id",
            "unit_section_id",
            "unit_order")
        .doesNotContain(
            "materialId",
            "contentHash",
            "sizeBytes",
            "mediaType",
            "fileName",
            "courseCohortId",
            "publishedAt",
            "courseSectionId",
            "unitSectionId",
            "unitOrder");
    assertThat(propertyNames(payloadProperties(document, "CourseMaterialRetiredEvent")))
        .contains("material_id", "course_cohort_id", "retired_by", "retired_at")
        .doesNotContain("materialId", "courseCohortId", "retiredBy", "retiredAt");
    assertThat(propertyNames(schemaProperties(document, "Ownership")))
        .containsExactlyInAnyOrder("uploaded_by", "owner_service")
        .doesNotContain("uploadedBy", "ownerService");
  }

  @Test
  void primaryAsyncApiMediaTypeEnumMatchesTheSupportedMediaTypes() throws IOException {
    Map<?, ?> document = readContract(PRIMARY_CONTRACT);
    Map<?, ?> mediaType =
        map(payloadProperties(document, "CourseMaterialPublishedEvent").get("media_type"));
    List<?> values = (List<?>) mediaType.get("enum");

    assertThat(values.stream().map(String::valueOf).toList())
        .containsExactlyInAnyOrderElementsOf(SupportedMediaTypes.ALL);
  }

  @Test
  void courseMaterialPublishedDeclaresSectionOriginAndInlineContent() throws IOException {
    // LLM-008 / v1.9.0: source_type suma SECTION y el payload transporta section_content inline.
    Map<?, ?> payload = payloadProperties(readContract(), "CourseMaterialPublishedEvent");
    assertThat((Set<String>) (Set<?>) payload.keySet()).contains("source_type", "section_content");

    Map<?, ?> sourceType = map(payload.get("source_type"));
    List<?> sourceTypes = (List<?>) sourceType.get("enum");
    assertThat(sourceTypes.stream().map(String::valueOf).toList())
        .containsExactlyInAnyOrder("FILE", "LINK", "VIDEO", "REPOSITORY", "SECTION");

    Map<?, ?> sectionContent = map(payload.get("section_content"));
    Map<?, ?> sectionProps = map(sectionContent.get("properties"));
    assertThat((Set<String>) (Set<?>) sectionProps.keySet()).containsExactly("format", "text");

    Map<?, ?> text = map(sectionProps.get("text"));
    assertThat(text.get("type")).isEqualTo("string");
    assertThat(text.get("minLength")).isEqualTo(1);
    assertThat(text.get("maxLength")).isEqualTo(100000);

    Map<?, ?> format = map(sectionProps.get("format"));
    assertThat(format.get("type")).isEqualTo("string");
    List<?> formats = (List<?>) format.get("enum");
    assertThat(formats.stream().map(String::valueOf).toList())
        .containsExactlyInAnyOrder("HTML", "MARKDOWN");
  }

  @Test
  void canonicalOperationsAreImplemented() throws IOException {
    Map<?, ?> operations = map(readContract().get("operations"));

    assertThat(operationStatus(operations, "consumeCourseMaterialPublished")).isEqualTo("implemented");
    assertThat(operationStatus(operations, "consumeCourseMaterialRetired")).isEqualTo("implemented");
    assertThat(operationStatus(operations, "publishMaterialIndexed")).isEqualTo("implemented");
    assertThat(operationStatus(operations, "publishMaterialIndexingFailed")).isEqualTo("implemented");
  }

  @Test
  void primaryAsyncApiUsesTheCanonicalRagEventsAndWireNames() throws IOException {
    Map<?, ?> document = readContract(PRIMARY_CONTRACT);
    Map<?, ?> operations = map(document.get("operations"));

    assertThat(operationStatus(operations, "consumeCourseMaterialPublished")).isEqualTo("implemented");
    assertThat(operationStatus(operations, "consumeCourseMaterialRetired")).isEqualTo("implemented");
    assertThat(propertyNames(payloadProperties(document, "CourseMaterialPublishedEvent")))
        .contains("material_id", "content_hash", "size_bytes", "course_cohort_id")
        .doesNotContain("materialId", "contentHash", "sizeBytes", "courseCohortId");
    assertThat(propertyNames(payloadProperties(document, "MaterialIndexingFailedEvent")))
        .containsExactlyInAnyOrder("material_id", "version", "course_cohort_id", "failure_reason");
    assertThat(propertyNames(schemaProperties(document, "EnvelopeEntrante")))
        .contains("event_id", "event_type", "event_version")
        .doesNotContain("eventId", "eventType", "eventVersion");
  }

  @Test
  void primaryAsyncApiDescribesWhatTheCodeConsumesAndPublishesToday() throws IOException {
    // LLM-008: el contrato tiene que nombrar los eventos reales de Cursos y de llm.
    Map<?, ?> document = readContract(PRIMARY_CONTRACT);
    Map<?, ?> operations = map(document.get("operations"));

    assertThat(operationStatus(operations, "consumeCourseCohortArchived")).isEqualTo("implemented");
    assertThat(operationStatus(operations, "consumeCourseArchived")).isEqualTo("implemented");
    assertThat(operationStatus(operations, "publishMaterialIndexed")).isEqualTo("implemented");
    assertThat(operationStatus(operations, "publishMaterialIndexingFailed")).isEqualTo("implemented");
    assertThat(operationStatus(operations, "consumeEvaluationNotifications")).isEqualTo("implemented");
    assertThat(propertyNames(payloadProperties(document, "CourseCohortArchivedEvent")))
        .containsExactlyInAnyOrder(
            "course_cohort_id", "course_base_id", "actor_id", "user_ids", "archived_at")
        .doesNotContain("final_state", "archived_by");
    assertThat(propertyNames(payloadProperties(document, "MaterialIndexedEvent")))
        .containsExactlyInAnyOrder("material_id", "version", "course_cohort_id", "chunk_count");
    Map<?, ?> schemas = map(map(document.get("components")).get("schemas"));
    assertThat(propertyNames(schemas))
        .doesNotContain("CourseMaterialEvent", "CourseMaterialRemovedEvent",
            "MaterialIngestionFailedEvent");
  }

  @Test
  void verificationResultIsPublishedWithTheOutboxPayload() throws IOException {
    Map<?, ?> document = readContract(PRIMARY_CONTRACT);
    Map<?, ?> channels = map(document.get("channels"));
    Map<?, ?> messages = map(map(channels.get("llm.events")).get("messages"));
    assertThat(map(messages.get("verificationResult")).get("$ref"))
        .isEqualTo("#/components/messages/VerificationResult");
    Map<?, ?> operation = map(map(document.get("operations")).get("publishVerificationResult"));
    assertThat(operation.get("action")).isEqualTo("send");
    assertThat(map(operation.get("channel")).get("$ref")).isEqualTo("#/channels/llm.events");
    assertThat(((List<?>) operation.get("messages")).stream().map(CourseMaterialIngestionAsyncApiContractTest::map)
        .map(message -> String.valueOf(message.get("$ref"))).toList())
        .containsExactly("#/channels/llm.events/messages/verificationResult");
    Map<?, ?> components = map(document.get("components"));
    Map<?, ?> message = map(map(components.get("messages")).get("VerificationResult"));
    assertThat(map(message.get("headers")).get("$ref")).isEqualTo("#/components/schemas/MessageHeaders");
    assertThat(map(message.get("payload")).get("$ref"))
        .isEqualTo("#/components/schemas/VerificationResultEvent");
    Map<?, ?> schema = schema(document, "VerificationResultEvent");
    Map<?, ?> body = map(((List<?>) schema.get("allOf")).get(1));
    Map<?, ?> properties = map(body.get("properties"));
    assertThat(map(properties.get("event_type")).get("const")).isEqualTo("VERIFICATION_RESULT");
    Map<?, ?> payload = map(properties.get("payload"));
    assertThat(propertyNames(map(payload.get("properties")))).containsExactlyInAnyOrder(
        "verification_result_id", "course_cohort_id", "deployment_id", "reason_code", "incident_id");
    Map<?, ?> fields = map(payload.get("properties"));
    for (String name : List.of("verification_result_id", "course_cohort_id", "deployment_id", "incident_id")) {
      assertThat(map(fields.get(name)).get("format")).isEqualTo("uuid");
    }
    assertThat(map(fields.get("incident_id")).get("type")).isEqualTo(List.of("string", "null"));
    assertThat(((List<?>) payload.get("required")).stream().map(String::valueOf).toList())
        .containsExactlyInAnyOrder(
        "verification_result_id", "course_cohort_id", "deployment_id", "reason_code", "incident_id");
  }

  private static Path findContract() {
    for (Path directory = Path.of("").toAbsolutePath(); directory != null; directory = directory.getParent()) {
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
    throw new IllegalStateException("No se encontró el contrato AsyncAPI de ingesta Courses–LLM");
  }

  private static Path findPrimaryContract() {
    for (Path directory = Path.of("").toAbsolutePath(); directory != null; directory = directory.getParent()) {
      Path candidate = directory.resolve("docs").resolve("contracts").resolve("llm-service.asyncapi.yaml");
      if (Files.exists(candidate)) {
        return candidate;
      }
    }
    throw new IllegalStateException("No se encontró el AsyncAPI principal de llm-service");
  }

  @SuppressWarnings("unchecked")
  private static Map<?, ?> readContract() throws IOException {
    return readContract(CONTRACT);
  }

  @SuppressWarnings("unchecked")
  private static Map<?, ?> readContract(Path path) throws IOException {
    return (Map<String, Object>) new Yaml().load(Files.readString(path));
  }

  private static String operationStatus(Map<?, ?> operations, String operation) {
    return (String) map(operations.get(operation)).get("x-implementation-status");
  }

  private static Map<?, ?> payloadProperties(Map<?, ?> document, String schemaName) {
    Map<?, ?> schema = schema(document, schemaName);
    List<?> allOf = (List<?>) schema.get("allOf");
    Map<?, ?> properties = map(map(allOf.get(1)).get("properties"));
    return map(map(properties.get("payload")).get("properties"));
  }

  private static Map<?, ?> schemaProperties(Map<?, ?> document, String schemaName) {
    return map(schema(document, schemaName).get("properties"));
  }

  private static Map<?, ?> schema(Map<?, ?> document, String schemaName) {
    Map<?, ?> schemas = map(map(document.get("components")).get("schemas"));
    return map(schemas.get(schemaName));
  }

  private static Set<String> propertyNames(Map<?, ?> properties) {
    return properties.keySet().stream().map(String.class::cast).collect(Collectors.toSet());
  }

  @SuppressWarnings("unchecked")
  private static Map<?, ?> map(Object value) {
    return value instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of();
  }
}
