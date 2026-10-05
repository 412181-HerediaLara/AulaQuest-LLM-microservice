package ar.edu.utn.frc.tup.piv.llm.contract;

import com.fasterxml.jackson.databind.BeanDescription;
import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import com.fasterxml.jackson.databind.introspect.BeanPropertyDefinition;
import com.fasterxml.jackson.databind.type.TypeFactory;
import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Slice;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * Analyses the HTTP wire surface declared by {@code @RestController} classes.
 *
 * <p>Two invariants are checked:
 *
 * <ol>
 *   <li>Every Jackson-effective property name reachable from a handler input (request body) or
 *       output (resolved return type) is snake_case.
 *   <li>No reachable type lives in an internal layer (domain, application, persistence) or in a
 *       {@code provider-*} module; those must be replaced by boundary DTOs.
 * </ol>
 *
 * <p>The analyzer is independent from discovery so it can be driven with fixtures; the real guard
 * ({@code SnakeCaseHttpContractTest}) feeds it the controllers found on the test classpath.
 */
public final class SnakeCaseHttpContractAnalyzer {

  /** Effective wire name every HTTP property and query parameter must match. */
  private static final Pattern SNAKE_CASE = Pattern.compile("^[a-z][a-z0-9]*(_[a-z0-9]+)*$");

  /**
   * Exemptions for names that are DATA, not HTTP wire schema, and therefore never forced to
   * snake_case. Kept as one named, commented block so the exemptions are explicit in review.
   *
   * <ul>
   *   <li><b>SCREAMING_SNAKE keys</b> ({@link #RUBRIC_DIMENSION_KEYS}): the explicit allow-list of
   *       rubric dimension names ({@code AUTONOMY}, {@code CLARITY}, {@code PROGRESSION}, {@code
   *       COMPLIANCE}, {@code EFFICIENCY}) that stay SCREAMING_SNAKE as data keys. Any other
   *       uppercase property in the HTTP schema is a naming violation.
   *   <li><b>Frozen property names</b> ({@link #EXEMPT_PROPERTY_NAMES}): {@code challengeContext}
   *       stays camelCase by the user decision of 2026-10-04.
   *   <li><b>Dynamic map names</b> ({@link #EXEMPT_DYNAMIC_MAP_NAMES}): the guide never inspects the
   *       keys of a {@code Map} (it only unwraps the map's value type), so a user-chosen dynamic
   *       key name never becomes a property and never reaches this rule. This set is a placeholder
   *       to pin a known container name explicitly if one is ever surfaced as a property.
   * </ul>
   */
  /**
   * Explicit allow-list of rubric dimension names kept as SCREAMING_SNAKE data keys by the user
   * decision of 2026-10-04. The previous open pattern {@code ^[A-Z][A-Z0-9_]*$} exempted any
   * uppercase property and hid real naming errors such as {@code CLIENT_ID}.
   */
  private static final Set<String> RUBRIC_DIMENSION_KEYS =
      Set.of("AUTONOMY", "CLARITY", "PROGRESSION", "COMPLIANCE", "EFFICIENCY");

  private static final Set<String> EXEMPT_PROPERTY_NAMES = Set.of("challengeContext");

  private static final Set<String> EXEMPT_DYNAMIC_MAP_NAMES = Set.of();

  /** Generic containers that are unwrapped to inspect the payload they carry. */
  private static final Set<String> WRAPPER_TYPES =
      Set.of(
          "ResponseEntity",
          "HttpEntity",
          "RequestEntity",
          "Optional",
          "CompletableFuture",
          "CompletionStage",
          "Callable",
          "DeferredResult",
          "ListenableFuture",
          "WebAsyncTask");

  /** Types whose wire shape cannot be verified statically; they are listed as opaque. */
  private static final Set<String> OPAQUE_SIMPLE_NAMES =
      Set.of(
          "ProblemDetail",
          "SseEmitter",
          "StreamingResponseBody",
          "ResponseBodyEmitter",
          "Resource",
          "MultipartFile",
          "Object",
          "JsonNode",
          "ObjectNode",
          "ArrayNode",
          "Void",
          "Class");

  /** Recursion guard: avoid pathological generic graphs. */
  private static final int MAX_DEPTH = 48;

  private final ObjectMapper mapper;

  /** Creates an analyzer with a plain {@link ObjectMapper} for introspection. */
  public SnakeCaseHttpContractAnalyzer() {
    this(new ObjectMapper());
  }

  /**
   * @param mapperParam mapper used to introspect effective property names (may be configured).
   */
  public SnakeCaseHttpContractAnalyzer(ObjectMapper mapperParam) {
    this.mapper = mapperParam;
  }

  /**
   * Analyses the given controllers.
   *
   * @param controllers controller classes to inspect (already discovered and filtered)
   * @return the per-controller report plus the flat, sorted list of violations
   */
  public AnalysisResult analyze(Collection<Class<?>> controllers) {
    List<ControllerReport> reports = new ArrayList<>();
    Set<String> allViolations = new TreeSet<>();

    for (Class<?> controller : controllers) {
      List<EndpointReport> endpoints = new ArrayList<>();
      Set<String> reachable = new LinkedHashSet<>();
      Set<String> opaques = new LinkedHashSet<>();
      Set<String> controllerViolations = new TreeSet<>();

      for (Method method : handlerMethods(controller)) {
        EndpointMapping mapping = mappingOf(method);
        if (mapping == null) {
          continue;
        }
        EndpointReport endpoint = analyzeEndpoint(controller, method, mapping);
        endpoints.add(endpoint);
        reachable.addAll(endpoint.reachable());
        opaques.addAll(endpoint.opaques());
        controllerViolations.addAll(endpoint.violations());
      }

      endpoints.sort(Comparator.comparing(EndpointReport::method));
      reports.add(
          new ControllerReport(
              controller.getSimpleName(),
              controller.getPackageName(),
              List.copyOf(endpoints),
              List.copyOf(reachable),
              List.copyOf(opaques),
              List.copyOf(controllerViolations)));
      allViolations.addAll(controllerViolations);
    }

    reports.sort(Comparator.comparing(ControllerReport::name));
    return new AnalysisResult(List.copyOf(reports), List.copyOf(allViolations));
  }

  /**
   * Renders the inventory markdown used to plan the migration units.
   *
   * @param result analysis result
   * @return markdown document
   */
  public String renderInventory(AnalysisResult result) {
    StringBuilder sb = new StringBuilder();
    sb.append("# snake_case HTTP contract inventory\n\n");
    sb.append("Generated at ").append(Instant.now()).append("\n\n");
    sb.append("- Controllers analyzed: ").append(result.controllers().size()).append("\n");
    sb.append("- Violations: ").append(result.violations().size()).append("\n\n");

    for (ControllerReport controller : result.controllers()) {
      sb.append("## ")
          .append(controller.name())
          .append(" (`")
          .append(controller.packageName())
          .append("`)\n\n");
      if (controller.endpoints().isEmpty()) {
        sb.append("_No handler methods discovered._\n\n");
      }
      for (EndpointReport endpoint : controller.endpoints()) {
        sb.append("### ")
            .append(String.join("/", endpoint.httpMethods()))
            .append(' ')
            .append(endpoint.path().isEmpty() ? "/" : endpoint.path())
            .append(" — `")
            .append(endpoint.method())
            .append("`\n\n");
        sb.append("- Input: ")
            .append(endpoint.inputTypes().isEmpty() ? "—" : String.join(", ", endpoint.inputTypes()))
            .append("\n");
        sb.append("- Output: ").append(String.join(", ", endpoint.outputTypes())).append("\n");
        if (!endpoint.reachable().isEmpty()) {
          sb.append("- Reachable: ").append(String.join(", ", endpoint.reachable())).append("\n");
        }
        if (!endpoint.opaques().isEmpty()) {
          sb.append("- Opaque: ").append(String.join(", ", endpoint.opaques())).append("\n");
        }
        if (!endpoint.violations().isEmpty()) {
          sb.append("- Violations:\n");
          for (String violation : endpoint.violations()) {
            sb.append("  - ").append(violation).append("\n");
          }
        }
        sb.append("\n");
      }
    }
    return sb.toString();
  }

  /**
   * Writes the inventory, creating parent directories when needed.
   *
   * @param path destination file
   * @param result analysis result
   * @throws IOException if the file cannot be written
   */
  public void writeInventory(Path path, AnalysisResult result) throws IOException {
    if (path.getParent() != null) {
      Files.createDirectories(path.getParent());
    }
    Files.writeString(path, renderInventory(result));
  }

  private EndpointReport analyzeEndpoint(
      Class<?> controller, Method method, EndpointMapping mapping) {
    String prefix = controller.getSimpleName() + "#" + method.getName() + " | ";
    EndpointTraversal traversal = new EndpointTraversal();
    TypeFactory typeFactory = mapper.getTypeFactory();
    List<String> inputTypes = new ArrayList<>();
    List<String> outputTypes = new ArrayList<>();

    for (Parameter parameter : method.getParameters()) {
      if (parameter.getAnnotation(RequestBody.class) != null) {
        JavaType type = typeFactory.constructType(parameter.getParameterizedType());
        inputTypes.add(label(type));
        collect(type, Direction.INPUT, traversal, 0);
      }
      RequestParam requestParam = parameter.getAnnotation(RequestParam.class);
      if (requestParam != null) {
        String name = requestParamName(parameter, requestParam);
        if (!SNAKE_CASE.matcher(name).matches()) {
          traversal.violation(
              "QUERY " + name + " -> expected \"" + toSnakeCase(name) + "\"");
        }
      }
    }

    JavaType returnType = typeFactory.constructType(method.getGenericReturnType());
    outputTypes.add(label(returnType));
    collect(returnType, Direction.OUTPUT, traversal, 0);

    List<String> violations =
        traversal.violations().stream().map(violation -> prefix + violation).toList();
    return new EndpointReport(
        method.getName(),
        mapping.httpMethods(),
        mapping.path(),
        List.copyOf(inputTypes),
        List.copyOf(outputTypes),
        List.copyOf(traversal.reachable()),
        List.copyOf(traversal.opaques()),
        violations);
  }

  private void collect(JavaType type, Direction direction, EndpointTraversal traversal, int depth) {
    if (type == null || depth > MAX_DEPTH) {
      return;
    }
    Class<?> raw = type.getRawClass();
    if (raw == void.class || raw == Void.class) {
      return;
    }
    if (raw == byte[].class) {
      traversal.opaque("byte[]");
      return;
    }
    if (raw.isArray()) {
      collect(type.getContentType(), direction, traversal, depth + 1);
      return;
    }
    if (isWrapper(raw)) {
      unwrap(type, raw, direction, traversal, depth);
      return;
    }
    if (isPageLike(raw)) {
      unwrap(type, raw, direction, traversal, depth);
      return;
    }
    if (Collection.class.isAssignableFrom(raw)) {
      JavaType content = type.getContentType();
      if (content == null && type.containedTypeCount() > 0) {
        content = type.containedType(0);
      }
      collect(content, direction, traversal, depth + 1);
      return;
    }
    if (Map.class.isAssignableFrom(raw)) {
      collect(mapValueType(type), direction, traversal, depth + 1);
      return;
    }
    if (isOpaque(raw)) {
      traversal.opaque(raw.getName());
      return;
    }
    if (raw.isEnum()) {
      return;
    }

    if (!traversal.visit(raw.getName())) {
      return;
    }
    traversal.reachable(raw.getName());
    if (isLeak(raw)) {
      traversal.leak(raw.getName());
    }
    if (raw.isAnnotationPresent(JsonNaming.class)) {
      traversal.violation(raw.getName() + " uses forbidden @JsonNaming");
    }

    List<BeanPropertyDefinition> properties;
    try {
      properties = properties(type, direction);
    } catch (RuntimeException ex) {
      traversal.opaque(raw.getName());
      return;
    }
    for (BeanPropertyDefinition property : properties) {
      String name = property.getName();
      if (name == null) {
        continue;
      }
      // Jackson drops properties it ignores (@JsonIgnore, @JsonIgnoreProperties): they leave no
      // accessor, so they are neither serialized nor deserialized and never reach the wire.
      if (!property.couldSerialize() && !property.couldDeserialize()) {
        continue;
      }
      if (!isExemptPropertyName(name) && !SNAKE_CASE.matcher(name).matches()) {
        traversal.violation(
            raw.getName() + "." + name + " -> expected \"" + toSnakeCase(name) + "\"");
      }
      collect(property.getPrimaryType(), direction, traversal, depth + 1);
    }
  }

  /**
   * @param name effective Jackson property name
   * @return true when the name is data (not wire schema) and therefore exempt from snake_case
   */
  public static boolean isExemptPropertyName(String name) {
    return RUBRIC_DIMENSION_KEYS.contains(name)
        || EXEMPT_PROPERTY_NAMES.contains(name)
        || EXEMPT_DYNAMIC_MAP_NAMES.contains(name);
  }

  private void unwrap(
      JavaType type, Class<?> raw, Direction direction, EndpointTraversal traversal, int depth) {
    JavaType inner = type.containedTypeCount() > 0 ? type.containedType(0) : firstBinding(type);
    if (inner == null) {
      traversal.opaque(raw.getName());
      return;
    }
    collect(inner, direction, traversal, depth + 1);
  }

  private List<BeanPropertyDefinition> properties(JavaType type, Direction direction) {
    BeanDescription description;
    if (direction == Direction.INPUT) {
      description = mapper.getDeserializationConfig().introspect(type);
    } else {
      description = mapper.getSerializationConfig().introspect(type);
    }
    return description.findProperties();
  }

  private static JavaType mapValueType(JavaType type) {
    JavaType content = type.getContentType();
    if (content != null) {
      return content;
    }
    return type.containedTypeCount() > 1 ? type.containedType(1) : null;
  }

  private static JavaType firstBinding(JavaType type) {
    if (type.getBindings() != null && type.getBindings().size() > 0) {
      return type.getBindings().getBoundType(0);
    }
    return null;
  }

  private static boolean isWrapper(Class<?> raw) {
    return WRAPPER_TYPES.contains(raw.getSimpleName());
  }

  private static boolean isPageLike(Class<?> raw) {
    return Page.class.isAssignableFrom(raw) || Slice.class.isAssignableFrom(raw);
  }

  private static boolean isOpaque(Class<?> raw) {
    if (raw.isPrimitive()) {
      return true;
    }
    if (OPAQUE_SIMPLE_NAMES.contains(raw.getSimpleName())) {
      return true;
    }
    String pkg = raw.getPackageName();
    return pkg.startsWith("java.")
        || pkg.startsWith("javax.")
        || pkg.startsWith("jakarta.")
        || pkg.startsWith("jdk.")
        || pkg.startsWith("sun.")
        || pkg.startsWith("com.fasterxml.jackson.databind.node");
  }

  /**
   * @param raw candidate class
   * @return true when the class belongs to a layer that must not reach the wire
   */
  public static boolean isLeak(Class<?> raw) {
    String pkg = raw.getPackageName();
    Set<String> segments = new LinkedHashSet<>(Arrays.asList(pkg.split("\\.")));
    return segments.contains("domain")
        || segments.contains("application")
        || segments.contains("persistence")
        || pkg.startsWith("ar.edu.utn.frc.tup.piv.llm.provider");
  }

  private static List<Method> handlerMethods(Class<?> controller) {
    List<Method> methods = new ArrayList<>();
    for (Class<?> current = controller;
        current != null && current != Object.class;
        current = current.getSuperclass()) {
      for (Method method : current.getDeclaredMethods()) {
        if (mappingOf(method) != null) {
          methods.add(method);
        }
      }
    }
    return methods;
  }

  private static EndpointMapping mappingOf(Method method) {
    GetMapping get = method.getAnnotation(GetMapping.class);
    if (get != null) {
      return new EndpointMapping(List.of("GET"), firstPath(get.value()));
    }
    PostMapping post = method.getAnnotation(PostMapping.class);
    if (post != null) {
      return new EndpointMapping(List.of("POST"), firstPath(post.value()));
    }
    PutMapping put = method.getAnnotation(PutMapping.class);
    if (put != null) {
      return new EndpointMapping(List.of("PUT"), firstPath(put.value()));
    }
    PatchMapping patch = method.getAnnotation(PatchMapping.class);
    if (patch != null) {
      return new EndpointMapping(List.of("PATCH"), firstPath(patch.value()));
    }
    DeleteMapping delete = method.getAnnotation(DeleteMapping.class);
    if (delete != null) {
      return new EndpointMapping(List.of("DELETE"), firstPath(delete.value()));
    }
    RequestMapping request = method.getAnnotation(RequestMapping.class);
    if (request != null) {
      List<String> httpMethods =
          request.method().length == 0
              ? List.of("ANY")
              : Arrays.stream(request.method()).map(RequestMethod::name).toList();
      return new EndpointMapping(httpMethods, firstPath(request.value()));
    }
    return null;
  }

  private static String firstPath(String[] values) {
    return values == null || values.length == 0 ? "" : values[0];
  }

  private static String requestParamName(Parameter parameter, RequestParam requestParam) {
    if (!requestParam.name().isEmpty()) {
      return requestParam.name();
    }
    if (!requestParam.value().isEmpty()) {
      return requestParam.value();
    }
    return parameter.getName();
  }

  private static String label(JavaType type) {
    return type == null ? "?" : type.getRawClass().getSimpleName();
  }

  /**
   * @param camel camelCase identifier
   * @return the snake_case wire name
   */
  public static String toSnakeCase(String camel) {
    return camel.replaceAll("([a-z0-9])([A-Z])", "$1_$2").toLowerCase(Locale.ROOT);
  }

  /** Direction of the JSON binding: request bodies deserialize, responses serialize. */
  private enum Direction {
    INPUT,
    OUTPUT
  }

  /** Result of analysing a set of controllers. */
  public record AnalysisResult(List<ControllerReport> controllers, List<String> violations) {}

  /** Per-controller roll-up. */
  public record ControllerReport(
      String name,
      String packageName,
      List<EndpointReport> endpoints,
      List<String> reachable,
      List<String> opaques,
      List<String> violations) {}

  /** Per-handler inspection detail. */
  public record EndpointReport(
      String method,
      List<String> httpMethods,
      String path,
      List<String> inputTypes,
      List<String> outputTypes,
      List<String> reachable,
      List<String> opaques,
      List<String> violations) {}

  private record EndpointMapping(List<String> httpMethods, String path) {}

  private static final class EndpointTraversal {
    private final Set<String> visited = new LinkedHashSet<>();
    private final Set<String> reachable = new LinkedHashSet<>();
    private final Set<String> opaques = new LinkedHashSet<>();
    private final Set<String> violations = new TreeSet<>();

    boolean visit(String className) {
      return visited.add(className);
    }

    void reachable(String className) {
      reachable.add(className);
    }

    void opaque(String className) {
      opaques.add(className);
    }

    void leak(String className) {
      violations.add("LEAK " + className);
    }

    void violation(String text) {
      violations.add(text);
    }

    Set<String> reachable() {
      return reachable;
    }

    Set<String> opaques() {
      return opaques;
    }

    Set<String> violations() {
      return violations;
    }
  }
}
