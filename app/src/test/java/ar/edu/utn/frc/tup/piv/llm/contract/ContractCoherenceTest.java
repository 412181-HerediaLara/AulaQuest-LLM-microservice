package ar.edu.utn.frc.tup.piv.llm.contract;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.contract.ContractSnakeCaseAnalyzer.FileResult;
import ar.edu.utn.frc.tup.piv.llm.contract.SnakeCaseHttpContractAnalyzer.AnalysisResult;
import ar.edu.utn.frc.tup.piv.llm.contract.SnakeCaseHttpContractAnalyzer.ControllerReport;
import ar.edu.utn.frc.tup.piv.llm.contract.fixtures.FixtureExposedGetterRequest;
import ar.edu.utn.frc.tup.piv.llm.contract.fixtures.FixtureIgnoredGetterRequest;
import com.fasterxml.jackson.databind.BeanDescription;
import com.fasterxml.jackson.databind.DeserializationConfig;
import com.fasterxml.jackson.databind.SerializationConfig;
import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.introspect.BeanPropertyDefinition;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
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
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.classreading.MetadataReader;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.web.bind.annotation.RestController;
import org.yaml.snakeyaml.Yaml;

/**
 * Closes the migration by proving the code and the HTTP contracts agree: the Jackson-effective
 * property names that the {@code @RestController}s emit or accept are declared in the published OpenAPI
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
  private static final String CREDITS = "docs/contracts/credit-economy.openapi.json";

  /** Lower bound so a broken discovery or contract read cannot make the test pass vacuously. */
  private static final int MIN_COVERED_TYPES = 25;

  private static final ObjectMapper MAPPER = new ObjectMapper();

  /** B8 channel: candidate contract not approved, routes disabled by default; published on ratification. */
  private static final String B8 = "MarketChannelDtos: /api/llm/internal/v1/credit-market is the unapproved B8 candidate"
      + " (docs/contracts/equipos/mercado-b8-creditos-ia-contrato-candidato.md), disabled by default";

  /**
   * Current wire names that belong to another contract or the local demo console. Every exception
   * identifies its DTO and route/schema boundary. This map must
   * exactly match the undeclared names, so stale exceptions and new undocumented properties fail.
   */
  private static final Map<String, String> KNOWN_UNDECLARED_WIRE_NAMES = Map.ofEntries(
      Map.entry("cohort_id", "AgentMentionRequest: POST /v1/agent/mentions is owned by another API contract;"
          + " also " + B8),
      Map.entry("allocated_credits", B8),
      Map.entry("available_credits", B8),
      Map.entry("backing_restricted", B8),
      Map.entry("capacity_pool_id", B8),
      Map.entry("commitments_pending", B8),
      Map.entry("credits_applied", B8),
      Map.entry("credits_delivered", B8),
      Map.entry("credits_in_use", B8),
      Map.entry("credits_policy", B8),
      Map.entry("credits_quantity", B8),
      Map.entry("credits_remaining", B8),
      Map.entry("delivered_credits", B8),
      Map.entry("delivery", B8),
      Map.entry("delivery_status", B8),
      Map.entry("hold_id", B8),
      Map.entry("offer_id", B8),
      Map.entry("order_id", B8),
      Map.entry("package_credits", B8),
      Map.entry("packages_available", B8),
      Map.entry("rejection_code", B8),
      Map.entry("released_credits", B8),
      Map.entry("reservation_id", B8),
      Map.entry("reservation_status", B8),
      Map.entry("reserved_credits", B8),
      Map.entry("restricted_credits", B8),
      Map.entry("down", "ProviderState: only the local moderation demo console emits this field"),
      Map.entry("message_id", "AgentMentionRequest: POST /v1/agent/mentions is owned by another API contract"),
      Map.entry("queue_pending", "ConsoleState: only the local moderation demo console emits this field"),
      Map.entry("sender_role", "AgentMentionRequest: POST /v1/agent/mentions is owned by another API contract"),
      Map.entry("supersedes_id", "DecisionRow: moderation admin console response is not part of the published moderation v1 contract"),
      Map.entry("thread_id", "AgentMentionRequest: POST /v1/agent/mentions is owned by another API contract"));

  @Test
  void controllerWireNamesAreDeclaredInTheHttpContracts() throws Exception {
    Path root = repoRoot();
    Map<String, Object> mainDocument = load(root.resolve(OPENAPI));
    Map<String, Object> moderationDocument = load(root.resolve(MODERACION));
    Map<String, Object> creditsDocument = load(root.resolve(CREDITS));

    // Every published contract, including the additive credits document, is guarded.
    List<FileResult> contractChecks = List.of(
        ContractSnakeCaseAnalyzer.analyzeOpenApi(OPENAPI, mainDocument),
        ContractSnakeCaseAnalyzer.analyzeOpenApi(MODERACION, moderationDocument),
        ContractSnakeCaseAnalyzer.analyzeOpenApi(CREDITS, creditsDocument));
    assertThat(contractChecks)
        .as("the OpenAPI documents must be snake_case before comparing them with the code")
        .allSatisfy(result -> assertThat(result.violations()).isEmpty());

    Set<String> declared = new TreeSet<>();
    collectNames(mainDocument, mainDocument, declared, new TreeSet<>());
    collectNames(moderationDocument, moderationDocument, declared, new TreeSet<>());
    collectNames(creditsDocument, creditsDocument, declared, new TreeSet<>());

    Map<String, Set<String>> schemas = new TreeMap<>();
    collectSchemaProperties(mainDocument, schemas);
    collectSchemaProperties(moderationDocument, schemas);
    collectSchemaProperties(creditsDocument, schemas);

    AnalysisResult analysis = new SnakeCaseHttpContractAnalyzer().analyze(discoverControllers());

    int covered = 0;
    Set<String> undeclared = new TreeSet<>();
    Set<String> uncoveredTypes = new TreeSet<>();
    Map<String, Set<String>> uncoveredWireProperties = new TreeMap<>();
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
        uncoveredWireProperties.put(type.getSimpleName(), emitted);
        Set<String> missing = new TreeSet<>(emitted);
        missing.removeAll(declared);
        undeclared.addAll(missing);
      }
    }

    System.out.println("[coherence] declared names: " + declared.size());
    System.out.println("[coherence] DTO types covered by a contract schema: " + covered);
    System.out.println("[coherence] DTO types without a covering schema: " + uncoveredTypes);
    System.out.println("[coherence] uncovered DTO properties: " + uncoveredWireProperties);
    System.out.println("[coherence] undeclared wire names: " + undeclared);

    assertThat(covered).as("DTO types matched to a contract schema").isGreaterThanOrEqualTo(MIN_COVERED_TYPES);
    assertThat(KNOWN_UNDECLARED_WIRE_NAMES.keySet())
        .as("the explicit exceptions must match exactly the names not declared in OpenAPI")
        .isEqualTo(undeclared);
    assertThat(KNOWN_UNDECLARED_WIRE_NAMES.values())
        .as("every tolerated wire name must explain which DTO/route remains outside the schema")
        .allSatisfy(reason -> assertThat(reason).isNotBlank());
  }

  @Test
  void jsonIgnoredGetterIsNotAWireNameButAnExposedOneIs() {
    assertThat(propertyNames(FixtureIgnoredGetterRequest.class)).containsExactly("some_field");
    assertThat(propertyNames(FixtureExposedGetterRequest.class))
        .containsExactlyInAnyOrder("some_field", "knownValue");
  }

  @Test
  void jsonUnwrappedPrefixesAndRepeatedNestedTypesAreCollected() {
    assertThat(propertyNames(UnwrappedFixture.class))
        .contains("first_value", "second_value");
  }

  record UnwrappedValue(String value) { }

  record UnwrappedFixture(
      @JsonUnwrapped(prefix = "first_") UnwrappedValue first,
      @JsonUnwrapped(prefix = "second_") UnwrappedValue second) { }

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
      collectProperties(MAPPER.getSerializationConfig().introspect(javaType), names,
          MAPPER.getSerializationConfig(), new LinkedHashSet<>(), "", "");
    }
    if (!output) {
      collectProperties(MAPPER.getDeserializationConfig().introspect(javaType), names,
          MAPPER.getDeserializationConfig(), new LinkedHashSet<>(), "", "");
    }
    return names;
  }

  private static void collectProperties(
      BeanDescription description, Set<String> names,
      com.fasterxml.jackson.databind.cfg.MapperConfig<?> config, Set<Class<?>> ancestors,
      String prefix, String suffix) {
    if (!ancestors.add(description.getBeanClass())) {
      return;
    }
    for (BeanPropertyDefinition property : description.findProperties()) {
      // Properties Jackson ignores (@JsonIgnore) keep a name but no accessor: not wire names.
      if (property.getName() != null && (property.couldSerialize() || property.couldDeserialize())) {
        JsonUnwrapped unwrapped = property.getPrimaryMember() == null ? null
            : property.getPrimaryMember().getAnnotation(JsonUnwrapped.class);
        if (unwrapped == null || !unwrapped.enabled()) {
          names.add(prefix + property.getName() + suffix);
        } else if (property.getPrimaryType() != null) {
          JavaType nestedType = property.getPrimaryType();
          BeanDescription nestedDescription = config instanceof SerializationConfig serializationConfig
              ? serializationConfig.introspect(nestedType)
              : ((DeserializationConfig) config).introspect(nestedType);
          Set<Class<?>> nestedAncestors = new LinkedHashSet<>(ancestors);
          collectProperties(nestedDescription, names, config, nestedAncestors,
              prefix + unwrapped.prefix(), unwrapped.suffix() + suffix);
        }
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
