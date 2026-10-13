package ar.edu.utn.frc.tup.piv.llm.contract;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.contract.ContractSnakeCaseAnalyzer.FileResult;
import ar.edu.utn.frc.tup.piv.llm.contract.SnakeCaseHttpContractAnalyzer.AnalysisResult;
import ar.edu.utn.frc.tup.piv.llm.contract.SnakeCaseHttpContractAnalyzer.ControllerReport;
import ar.edu.utn.frc.tup.piv.llm.contract.fixtures.FixtureExposedGetterRequest;
import ar.edu.utn.frc.tup.piv.llm.contract.fixtures.FixtureIgnoredGetterRequest;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.fasterxml.jackson.databind.BeanDescription;
import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.introspect.AnnotatedMember;
import com.fasterxml.jackson.databind.introspect.BeanPropertyDefinition;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.classreading.MetadataReader;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.web.bind.annotation.RestController;
import org.yaml.snakeyaml.Yaml;

/**
 * Closes the migration by proving the code and the HTTP contracts agree: the Jackson-effective
 * property names that the {@code @RestController}s emit or accept are declared in the two OpenAPI
 * documents. It bridges the U01 controller analyzer and the U02 contract parser, so a boundary DTO
 * that renames a field without updating its contract fails here.
 *
 * <p>Strategy: the contracts document only the routes with a controller and were written against the
 * internal concepts, so a schema is matched to a DTO by property containment rather than by name.
 * A DTO is <em>covered</em> when some schema (with {@code allOf}/{@code $ref} resolved) declares
 * every one of its wire names; the test asserts a floor of covered DTOs. Any wire name not declared
 * anywhere must belong to the documented, deliberate gap of endpoints still absent from the
 * OpenAPI (listed in {@link #KNOWN_UNDECLARED_WIRE_NAMES}); a new undeclared name fails.
 */
class ContractCoherenceTest {

  private static final String BASE_PACKAGE = "ar.edu.utn.frc.tup.piv.llm";
  private static final String FIXTURE_PREFIX = BASE_PACKAGE + ".contract.fixtures";
  private static final String OPENAPI = "docs/contracts/llm-service.openapi.yaml";
  private static final String MODERACION = "docs/contracts/llm-service-v1-moderacion.openapi.yaml";

  /** Lower bound so a broken discovery or contract read cannot make the test pass vacuously. */
  private static final int MIN_COVERED_TYPES = 25;

  private static final ObjectMapper MAPPER = new ObjectMapper();

  /**
   * Wire names that live only on endpoints the OpenAPI deliberately does not document (the
   * {@code OpenApiContractTest} reports ~17 undocumented routes). They are data for the report, not
   * a licence: a new name here, or a renamed documented field, is a failure.
   */
  private static final Set<String> KNOWN_UNDECLARED_WIRE_NAMES = Set.of(
      "active",
      "adapter_version",
      "admin_tests",
      "appeal_id",
      "appeal_reason",
      "at",
      "avg_latency_ms",
      "base64_data",
      "breaker",
      "budgets",
      "by_function",
      "calls",
      "candidate_slot",
      "capabilities",
      "chat_verified_at",
      "chunk_count",
      "classification",
      "cohort_id",
      "configured_at",
      "cost_usd",
      "course_family_id",
      "credential_fields",
      "credential_id",
      "credential_name",
      "down",
      "elementos_encontrados",
      "errors",
      "evaluations",
      "expiration_reason",
      "file_name",
      "file_size_bytes",
      "has_appeal",
      "height",
      "hint",
      "identity",
      "image_index",
      "incident_id",
      "input_tokens",
      "interpretacion",
      "mae_spread",
      "mask",
      "max_calls",
      "max_cost_usd",
      "mermaid_code",
      "message_id",
      "message_preview",
      "model",
      "model_discovery",
      "outcome",
      "output_tokens",
      "page_count",
      "pending_chunks",
      "period",
      "position",
      "preview_text",
      "provider_fingerprint",
      "providers",
      "purged_at",
      "queue_pending",
      "reason_code",
      "required",
      "resolution",
      "resolution_reason",
      "resolved_at",
      "resolved_by",
      "routing_mode",
      "run",
      "runs",
      "safety",
      "secret",
      // AgentMentionRequest (agent mentions, not in the OpenAPI). Until moderation 3.0.0 the moderation request
      // declared this name too (sender_role), which hid the gap; the field left that contract on purpose.
      "sender_role",
      "seed",
      "similarity_score",
      "stage",
      "streaming",
      "structured_json",
      "student_id",
      "supersedes_id",
      "temperature",
      "template_origin_version_id",
      "thread_id",
      "timeout_ms",
      "tipo_diagrama",
      "title_hint",
      "titulo_detectado",
      "top_p",
      "total_elements",
      "total_pages",
      "uploaded_at",
      "user_id",
      "verdict",
      "width");

  @Test
  void controllerWireNamesAreDeclaredInTheHttpContracts() throws Exception {
    Path root = repoRoot();
    Map<String, Object> mainDocument = load(root.resolve(OPENAPI));
    Map<String, Object> moderationDocument = load(root.resolve(MODERACION));

    // Both contracts must themselves travel in snake_case (reuses the U02 parser).
    List<FileResult> contractChecks = List.of(
        ContractSnakeCaseAnalyzer.analyzeOpenApi(OPENAPI, mainDocument),
        ContractSnakeCaseAnalyzer.analyzeOpenApi(MODERACION, moderationDocument));
    assertThat(contractChecks)
        .as("the OpenAPI documents must be snake_case before comparing them with the code")
        .allSatisfy(result -> assertThat(result.violations()).isEmpty());

    Set<String> declared = new TreeSet<>();
    collectNames(mainDocument, mainDocument, declared, new TreeSet<>());
    collectNames(moderationDocument, moderationDocument, declared, new TreeSet<>());

    Map<String, Set<String>> schemas = new TreeMap<>();
    collectSchemaProperties(mainDocument, schemas);
    collectSchemaProperties(moderationDocument, schemas);

    AnalysisResult analysis = new SnakeCaseHttpContractAnalyzer().analyze(discoverControllers());

    int covered = 0;
    Set<String> undeclared = new TreeSet<>();
    Set<String> uncoveredTypes = new TreeSet<>();
    for (Class<?> type : reachableTypes(analysis)) {
      Set<String> emitted = propertyNames(type);
      emitted.removeIf(SnakeCaseHttpContractAnalyzer::isExemptPropertyName);
      if (emitted.isEmpty()) {
        continue;
      }
      if (schemas.values().stream().anyMatch(schema -> schema.containsAll(emitted))) {
        covered++;
      } else {
        uncoveredTypes.add(type.getSimpleName());
        Set<String> missing = new TreeSet<>(emitted);
        missing.removeAll(declared);
        undeclared.addAll(missing);
      }
    }

    System.out.println("[coherence] declared names: " + declared.size());
    System.out.println("[coherence] DTO types covered by a contract schema: " + covered);
    System.out.println("[coherence] DTO types without a covering schema: " + uncoveredTypes);
    System.out.println("[coherence] undeclared wire names: " + undeclared);

    assertThat(covered).as("DTO types matched to a contract schema").isGreaterThanOrEqualTo(MIN_COVERED_TYPES);
    assertThat(undeclared)
        .as("wire names emitted by controllers but not declared in any OpenAPI, beyond the documented gaps")
        .isSubsetOf(KNOWN_UNDECLARED_WIRE_NAMES);
  }

  @Test
  void jsonIgnoredGetterIsNotAWireNameButAnExposedOneIs() {
    assertThat(propertyNames(FixtureIgnoredGetterRequest.class)).containsExactly("some_field");
    assertThat(propertyNames(FixtureExposedGetterRequest.class))
        .containsExactlyInAnyOrder("some_field", "knownValue");
  }

  /** Distinct DTO classes reachable from the controller handlers. */
  private static Set<Class<?>> reachableTypes(AnalysisResult analysis) {
    Set<Class<?>> types = new LinkedHashSet<>();
    for (ControllerReport report : analysis.controllers()) {
      for (String className : report.reachable()) {
        try {
          types.add(Class.forName(className));
        } catch (ClassNotFoundException exception) {
          // A reachable type outside the test classpath cannot be compared; skip it.
        }
      }
    }
    return types;
  }

  /**
   * Effective wire names of a DTO in the direction it travels: request types deserialize, response
   * types serialize, and everything else is treated as symmetric. This avoids counting getter-only
   * validation helpers (e.g. {@code context_positions_unique}) or write-only discard fields as wire
   * fields, which is how the U01 analyzer introspects them too.
   */
  private static Set<String> propertyNames(Class<?> type) {
    String simple = type.getSimpleName();
    boolean input = simple.endsWith("Request") || simple.endsWith("Input")
        || simple.endsWith("Body") || simple.endsWith("Command");
    boolean output = simple.endsWith("Response") || simple.endsWith("Dto");
    JavaType javaType = MAPPER.constructType(type);
    Set<String> names = new TreeSet<>();
    if (!input) {
      Function<JavaType, BeanDescription> serialization =
          MAPPER.getSerializationConfig()::introspect;
      collectProperties(serialization.apply(javaType), names, serialization);
    }
    if (!output) {
      Function<JavaType, BeanDescription> deserialization =
          MAPPER.getDeserializationConfig()::introspect;
      collectProperties(deserialization.apply(javaType), names, deserialization);
    }
    return names;
  }

  private static void collectProperties(
      BeanDescription description,
      Set<String> names,
      Function<JavaType, BeanDescription> introspector) {
    for (BeanPropertyDefinition property : description.findProperties()) {
      // Properties Jackson ignores (@JsonIgnore) keep a name but no accessor: not wire names.
      if (property.getName() == null || !(property.couldSerialize() || property.couldDeserialize())) {
        continue;
      }
      // @JsonUnwrapped puts the nested type's properties at this level: the component's own name
      // never travels on the wire, so it is replaced by the names of the type it flattens.
      AnnotatedMember member = property.getPrimaryMember();
      if (member != null && member.hasAnnotation(JsonUnwrapped.class)) {
        collectProperties(introspector.apply(property.getPrimaryType()), names, introspector);
      } else {
        names.add(property.getName());
      }
    }
  }

  /** Declared property names of every {@code components.schemas.<name>}, with refs resolved. */
  private static void collectSchemaProperties(
      Map<String, Object> document, Map<String, Set<String>> schemas) {
    Object components = document.get("components");
    if (!(components instanceof Map<?, ?> componentsMap)) {
      return;
    }
    Object schemaSection = componentsMap.get("schemas");
    if (!(schemaSection instanceof Map<?, ?> schemaMap)) {
      return;
    }
    for (Map.Entry<?, ?> entry : schemaMap.entrySet()) {
      if (!(entry.getKey() instanceof String name)) {
        continue;
      }
      Set<String> properties = new TreeSet<>();
      collectNames(document, entry.getValue(), properties, new TreeSet<>());
      schemas.computeIfAbsent(name, key -> new TreeSet<>()).addAll(properties);
    }
  }

  /**
   * Recursively collects body-property, {@code required} and query-parameter names, resolving
   * internal {@code $ref} pointers (so {@code allOf} compositions are not lost) and guarding cycles.
   */
  private static void collectNames(
      Map<String, Object> root, Object node, Set<String> names, Set<String> visitedRefs) {
    if (node instanceof Map<?, ?> map) {
      Object ref = map.get("$ref");
      if (ref instanceof String refValue) {
        if (visitedRefs.add(refValue)) {
          collectNames(root, resolvePointer(root, refValue), names, visitedRefs);
        }
        return;
      }
      Object properties = map.get("properties");
      if (properties instanceof Map<?, ?> propertyMap) {
        for (Object key : propertyMap.keySet()) {
          if (key instanceof String name) {
            names.add(name);
          }
        }
      }
      Object required = map.get("required");
      if (required instanceof List<?> list) {
        for (Object name : list) {
          if (name instanceof String text) {
            names.add(text);
          }
        }
      }
      if ("query".equals(map.get("in")) && map.get("name") instanceof String name) {
        names.add(name);
      }
      for (Object value : map.values()) {
        collectNames(root, value, names, visitedRefs);
      }
    } else if (node instanceof List<?> list) {
      for (Object value : list) {
        collectNames(root, value, names, visitedRefs);
      }
    }
  }

  private static Object resolvePointer(Map<String, Object> root, String ref) {
    if (!ref.startsWith("#/")) {
      return null;
    }
    Object current = root;
    for (String rawToken : ref.substring(2).split("/", -1)) {
      String token = rawToken.replace("~1", "/").replace("~0", "~");
      if (current instanceof Map<?, ?> map) {
        current = map.get(token);
      } else if (current instanceof List<?> list && token.matches("\\d+")) {
        int index = Integer.parseInt(token);
        current = index >= 0 && index < list.size() ? list.get(index) : null;
      } else {
        return null;
      }
    }
    return current;
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> load(Path file) throws IOException {
    try (InputStream in = Files.newInputStream(file)) {
      return (Map<String, Object>) new Yaml().load(in);
    }
  }

  private static List<Class<?>> discoverControllers() throws ClassNotFoundException {
    AnnotationTypeFilter restControllerFilter = new AnnotationTypeFilter(RestController.class);
    ClassPathScanningCandidateComponentProvider scanner =
        new ClassPathScanningCandidateComponentProvider(false) {
          @Override
          protected boolean isCandidateComponent(MetadataReader metadataReader) throws IOException {
            return restControllerFilter.match(metadataReader, getMetadataReaderFactory());
          }
        };
    scanner.addIncludeFilter(restControllerFilter);

    List<Class<?>> controllers = new ArrayList<>();
    for (BeanDefinition definition : scanner.findCandidateComponents(BASE_PACKAGE)) {
      String className = definition.getBeanClassName();
      if (className == null || className.startsWith(FIXTURE_PREFIX)) {
        continue;
      }
      Class<?> type = Class.forName(className);
      if (type.isInterface() || Modifier.isAbstract(type.getModifiers())) {
        continue;
      }
      controllers.add(type);
    }
    return controllers;
  }

  /** Walks up from the working directory to the repository root (works from the root or {@code app/}). */
  private static Path repoRoot() {
    for (Path directory = Path.of("").toAbsolutePath(); directory != null; directory = directory.getParent()) {
      if (Files.exists(directory.resolve(OPENAPI))) {
        return directory;
      }
    }
    throw new IllegalStateException("No se encontró la raíz del repo desde " + Path.of("").toAbsolutePath());
  }
}
