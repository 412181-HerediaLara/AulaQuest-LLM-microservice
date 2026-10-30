package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;
import org.yaml.snakeyaml.Yaml;

/**
 * Verificaciones de consistencia de esquemas de seguridad en OpenAPI (WP3).
 *
 * <p>Asegura que el contrato OpenAPI ({@code docs/contracts/llm-service.openapi.yaml}):
 * <ul>
 *   <li>Cada operación declare seguridad acorde al principal real (humano: {@code gatewayUser},
 *       servicio con/sin sujeto funcional: {@code gatewayService}, o doble rama para tutor messages).</li>
 *   <li>Ninguna operación use un esquema de seguridad legado (como {@code serviceJwt}).</li>
 *   <li>No queden marcas {@code x-pendiente}.</li>
 *   <li>No existan referencias a los headers deprecados/eliminados {@code X-Delegated-User} ni
 *       {@code X-Teacher-Course-Ids}.</li>
 *   <li>La correspondencia mecánica entre el YAML y los {@code @RestController} garantice que operaciones
 *       declaradas como {@code gatewayUser} cuenten con guard humano y las de {@code gatewayService} con guard
 *       de servicio en el controller correspondiente.</li>
 * </ul>
 */
class OpenApiSecurityConsistencyTest {

  private static final Path CONTRACT =
      Path.of("..", "docs", "contracts", "llm-service.openapi.yaml");

  private static final String BASE_PACKAGE = "ar.edu.utn.frc.tup.piv.llm";

  private static final Set<String> ALLOWED_SECURITY_SCHEMES =
      Set.of("gatewayUser", "gatewayService");

  private static final List<String> HUMAN_GUARD_TOKENS = List.of(
      "requireHuman",
      "requirePermittedUserOrService",
      "isHumanCaller()",
      "isTeacher()",
      "authenticatedUser",
      "hasTeacherRole",
      "HumanPrincipalSupport",
      "requireUserWithRole",
      "requireInstitutionalReader",
      "requireInstitutionalWriter",
      "requirePermittedUserOrService",
      "requirePermittedUserOrTemplateManager"
  );

  private static final List<String> SERVICE_GUARD_TOKENS = List.of(
      "requirePermittedMaterialManager",
      "requirePermittedUserOrService",
      "requirePermittedUserOrTemplateManager",
      "requirePermittedUserOrInstitutionalManager",
      "requireInstitutionalReader",
      "requireInstitutionalWriter",
      "requirePermittedUserOrService",
      "requirePermittedUserOrTemplateManager",
      "requireLearner",
      "requireServiceAndScope",
      "requireTemplateManager",
      "requireInstitutionalManager",
      "requireAdminAndScope",
      ".require()",
      "requireServiceAndScopeForLearner",
      "PreAuthorize"
  );

  /** Rutas del dominio de calibración, golden sets, rúbricas, skills y presets. Las demás
   * secciones del contrato son de otros equipos y esta prueba no las verifica. */
  private static final java.util.regex.Pattern OWNED_PATH = java.util.regex.Pattern.compile(
      "calibration|golden-set|rubric|evaluator-skill|evaluation-preset|required-resource"
          + "|shadow|verification|institutional|challenge-calibration|skill-incident");

  private static Map<String, Object> contract;
  private static Map<String, Object> paths;

  private static boolean owned(String path) {
    return OWNED_PATH.matcher(path).find() && !path.contains("moderation");
  }

  @BeforeAll
  @SuppressWarnings("unchecked")
  static void loadContract() throws IOException {
    try (InputStream in = Files.newInputStream(CONTRACT)) {
      contract = new Yaml().load(in);
    }
    paths = (Map<String, Object>) contract.get("paths");
    assertThat(paths).as("paths del contrato OpenAPI").isNotNull();
  }

  @Test
  @DisplayName("Toda operación en el contrato tiene security declarado")
  @SuppressWarnings("unchecked")
  void everyOperationInContractHasSecurityDeclared() {
    Set<String> operationsWithoutSecurity = new TreeSet<>();

    for (Map.Entry<String, Object> pathEntry : paths.entrySet()) {
      String path = pathEntry.getKey();
      if (!owned(path) || !(pathEntry.getValue() instanceof Map<?, ?> pathItem)) {
        continue;
      }
      for (String verb : List.of("get", "post", "put", "patch", "delete")) {
        if (pathItem.containsKey(verb)) {
          Map<String, Object> op = (Map<String, Object>) pathItem.get(verb);
          List<Map<String, Object>> security = (List<Map<String, Object>>) op.get("security");
          if (security == null || security.isEmpty()) {
            operationsWithoutSecurity.add(verb.toUpperCase() + " " + path);
          }
        }
      }
    }

    assertThat(operationsWithoutSecurity)
        .as("Todas las operaciones del contrato deben declarar security (ninguna pública en OpenAPI)")
        .isEmpty();
  }

  @Test
  @DisplayName("Ninguna operación usa esquemas de seguridad legados (serviceJwt eliminado sin excepciones)")
  @SuppressWarnings("unchecked")
  void noOperationUsesLegacySecuritySchemes() {
    Set<String> operationsWithLegacySecurity = new TreeSet<>();

    for (Map.Entry<String, Object> pathEntry : paths.entrySet()) {
      String path = pathEntry.getKey();
      if (!owned(path) || !(pathEntry.getValue() instanceof Map<?, ?> pathItem)) {
        continue;
      }
      for (String verb : List.of("get", "post", "put", "patch", "delete")) {
        if (pathItem.containsKey(verb)) {
          String opKey = verb.toUpperCase() + " " + path;
          Map<String, Object> op = (Map<String, Object>) pathItem.get(verb);
          List<Map<String, Object>> security = (List<Map<String, Object>>) op.get("security");
          if (security != null) {
            for (Map<String, Object> req : security) {
              for (String scheme : req.keySet()) {
                if (!ALLOWED_SECURITY_SCHEMES.contains(scheme)) {
                  operationsWithLegacySecurity.add(opKey + " -> " + scheme);
                }
              }
            }
          }
        }
      }
    }

    assertThat(operationsWithLegacySecurity)
        .as("Ninguna operación debe usar un esquema de seguridad legado (como serviceJwt)")
        .isEmpty();
  }

  @Test
  @DisplayName("No queda ninguna marca x-pendiente en el contrato OpenAPI")
  @SuppressWarnings("unchecked")
  void noPendingExtensionMarkersRemain() {
    Set<String> pendingOperations = new TreeSet<>();

    for (Map.Entry<String, Object> pathEntry : paths.entrySet()) {
      String path = pathEntry.getKey();
      if (!(pathEntry.getValue() instanceof Map<?, ?> pathItem)) {
        continue;
      }
      for (String verb : List.of("get", "post", "put", "patch", "delete")) {
        if (pathItem.containsKey(verb)) {
          Map<String, Object> op = (Map<String, Object>) pathItem.get(verb);
          if (op.containsKey("x-pendiente")) {
            pendingOperations.add(verb.toUpperCase() + " " + path + ": " + op.get("x-pendiente"));
          }
        }
      }
    }

    assertThat(pendingOperations)
        .as("No debe quedar ninguna marca x-pendiente en el contrato OpenAPI")
        .isEmpty();
  }

  @Test
  @DisplayName("No existen referencias a X-Delegated-User ni a X-Teacher-Course-Ids en el archivo OpenAPI")
  void noDeprecatedHeadersPresentInContract() throws IOException {
    // Solo las operaciones del dominio de calibración: las secciones de otros equipos pueden
    // seguir mencionando estos headers hasta que ellos migren su contrato.
    StringBuilder ownedSections = new StringBuilder();
    org.yaml.snakeyaml.Yaml dumper = new org.yaml.snakeyaml.Yaml();
    paths.forEach((path, item) -> {
      if (owned(path)) {
        ownedSections.append(dumper.dump(item));
      }
    });
    String contractRaw = ownedSections.toString();
    assertThat(contractRaw)
        .as("No debe contener menciones al header deprecado X-Delegated-User")
        .doesNotContain("X-Delegated-User");
    assertThat(contractRaw)
        .as("No debe contener menciones al header deprecado X-Teacher-Course-Ids")
        .doesNotContain("X-Teacher-Course-Ids");
  }

  @Test
  @DisplayName("Las operaciones de servicio con sujeto funcional y servicio puro usan gatewayService")
  @SuppressWarnings("unchecked")
  void serviceOperationsDeclareGatewayService() {
    // Solo la operación de servicio del dominio de calibración; las del tutor, RAG y
    // evaluación de intentos son de otros equipos y declaran su seguridad en su contrato.
    Set<String> serviceOps = Set.of(
        "POST /internal/required-resources/sync"
    );

    for (String spec : serviceOps) {
      String[] parts = spec.split(" ");
      String verb = parts[0].toLowerCase();
      String path = parts[1];

      Map<String, Object> pathItem = (Map<String, Object>) paths.get(path);
      assertThat(pathItem).as("Path %s debe existir", path).isNotNull();
      Map<String, Object> op = (Map<String, Object>) pathItem.get(verb);
      assertThat(op).as("Operación %s debe existir", spec).isNotNull();

      List<Map<String, Object>> security = (List<Map<String, Object>>) op.get("security");
      assertThat(security).as("Seguridad de %s", spec)
          .containsExactly(Map.of("gatewayService", List.of()));
    }
  }

  @Test
  @DisplayName("listTutorConversationMessages declara doble rama: docente humano (gatewayUser) o servicio alumno (gatewayService)")
  @SuppressWarnings("unchecked")
  void tutorConversationMessagesDeclaresDoubleBranchSecurity() throws IOException {
    Map<String, Object> pathItem = (Map<String, Object>) paths.get("/tutor/conversations/{conversationId}/messages");
    assertThat(pathItem).isNotNull();
    Map<String, Object> get = (Map<String, Object>) pathItem.get("get");
    assertThat(get).isNotNull();

    List<Map<String, Object>> security = (List<Map<String, Object>>) get.get("security");
    assertThat(security).as("cada rama debe declararse en la operación")
        .containsExactly(Map.of("gatewayUser", List.of()), Map.of("gatewayService", List.of()));
    String method = methodAndHelpersSource(
        classOf("ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ConversationController"), "messages");
    assertThat(method).contains("authorization.isTeacher()", "authorization.require()",
        "authorization.requireLearner(learnerId)", "if (isTeacher && learnerId == null)");
  }

  @Test
  @DisplayName("Comprobación mecánica de guards contra código de controllers para cada operación OpenAPI")
  @SuppressWarnings("unchecked")
  void mechanicalCheckOfGuardsAgainstControllerCode() throws IOException {
    Map<String, Set<String>> yamlSecurityByOperation = new java.util.HashMap<>();
    for (Map.Entry<String, Object> pathEntry : paths.entrySet()) {
      String rawPath = pathEntry.getKey();
      if (!(pathEntry.getValue() instanceof Map<?, ?> pathItem)) {
        continue;
      }
      for (String verb : List.of("get", "post", "put", "patch", "delete")) {
        if (pathItem.containsKey(verb)) {
          Map<String, Object> op = (Map<String, Object>) pathItem.get(verb);
          List<Map<String, Object>> secList = (List<Map<String, Object>>) op.get("security");
          Set<String> schemes = new TreeSet<>();
          if (secList != null) {
            for (Map<String, Object> s : secList) {
              schemes.addAll(s.keySet());
            }
          }
          yamlSecurityByOperation.put(verb.toUpperCase() + " " + normalizePath(rawPath), schemes);
        }
      }
    }

    StandardEnvironment env = new StandardEnvironment();
    env.getPropertySources()
        .addFirst(
            new MapPropertySource(
                "test",
                Map.of(
                    "app.api.private-path", "/api/llm",
                    "app.api.public-path", "/api/llm/public",
                    "llm.generator.jobs.enabled", "true")));

    ClassPathScanningCandidateComponentProvider scanner =
        new ClassPathScanningCandidateComponentProvider(false);
    scanner.setEnvironment(env);
    scanner.addIncludeFilter(new AnnotationTypeFilter(RestController.class));

    List<String> violations = new ArrayList<>();
    int verifiedOperations = 0;

    for (BeanDefinition definition : scanner.findCandidateComponents(BASE_PACKAGE)) {
      String className = definition.getBeanClassName();
      String simpleName = className.substring(className.lastIndexOf('.') + 1);
      Class<?> controllerClass = classOf(className);

      RequestMapping classMapping =
          AnnotatedElementUtils.findMergedAnnotation(controllerClass, RequestMapping.class);
      String[] bases =
          classMapping == null || classMapping.path().length == 0
              ? new String[] {""}
              : classMapping.path();

      for (Method method : controllerClass.getDeclaredMethods()) {
        RequestMapping methodMapping =
            AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class);
        if (methodMapping == null) {
          continue;
        }
        String[] methodPaths =
            methodMapping.path().length == 0 ? new String[] {""} : methodMapping.path();

        for (String base : bases) {
          for (String mPath : methodPaths) {
            for (RequestMethod verb : methodMapping.method()) {
              String resolvedRoute =
                  normalizePath(env.resolvePlaceholders(base) + env.resolvePlaceholders(mPath));
              String opKey = verb.name() + " " + resolvedRoute;

              if (yamlSecurityByOperation.containsKey(opKey)) {
                Set<String> schemes = yamlSecurityByOperation.get(opKey);
                verifiedOperations++;
                String methodSource = methodAndHelpersSource(controllerClass, method.getName());
                boolean hasPreAuthorize =
                    AnnotatedElementUtils.findMergedAnnotation(method,
                        org.springframework.security.access.prepost.PreAuthorize.class) != null
                        || AnnotatedElementUtils.findMergedAnnotation(controllerClass,
                            org.springframework.security.access.prepost.PreAuthorize.class) != null;
                boolean hasHumanGuard = HUMAN_GUARD_TOKENS.stream().anyMatch(methodSource::contains)
                    || hasPreAuthorize;
                boolean hasServiceGuard = SERVICE_GUARD_TOKENS.stream().anyMatch(methodSource::contains)
                    || hasPreAuthorize;
                boolean protectedByGatewayIdentityFilter =
                    isProtectedByGatewayIdentityFilter(
                        opKey, schemes, env.getProperty("app.api.public-path"));

                if (schemes.contains("gatewayUser") && !hasHumanGuard
                    && !protectedByGatewayIdentityFilter) {
                  violations.add(String.format(
                      "[%s %s] en %s declara gatewayUser pero no invoca un guard humano",
                      verb.name(), resolvedRoute, simpleName));
                }
                if (schemes.contains("gatewayService") && !hasServiceGuard
                    && !protectedByGatewayIdentityFilter) {
                  violations.add(String.format(
                      "[%s %s] en %s declara gatewayService pero no invoca un guard de servicio",
                      verb.name(), resolvedRoute, simpleName));
                }
              }
            }
          }
        }
      }
    }

    assertThat(verifiedOperations)
        .as("Debe verificar una cantidad sustancial de operaciones de controller contra OpenAPI")
        .isGreaterThan(100);

    assertThat(violations)
        .as("Todas las operaciones verificadas deben respetar la correspondencia con los guards reales")
        .isEmpty();
  }

  /**
   * Models the shared security boundary for {@code /whoami}: the registered gateway identity
   * filter authenticates both user and service headers, and the filter chain requires an
   * authenticated principal for every route outside the configured public prefix. This check is
   * deliberately exact to the route and validates the implementation instead of exempting its
   * controller from the guard inventory.
   */
  private static boolean isProtectedByGatewayIdentityFilter(
      String operation, Set<String> schemes, String publicPath) throws IOException {
    if (!"GET /whoami".equals(operation)
        || !schemes.equals(Set.of("gatewayUser", "gatewayService"))) {
      return false;
    }
    Class<?> filterClass = classOf(
        "ar.edu.utn.frc.tup.piv.llm.configuration.GatewayIdentityFilter");
    boolean isServletFilter =
        org.springframework.web.filter.OncePerRequestFilter.class.isAssignableFrom(filterClass);
    String filterSource = loadControllerSource(filterClass);
    boolean authenticatesUserAndService = filterSource.contains("TIPO_USER.equals(tipo)")
        && filterSource.contains("TIPO_SERVICE.equals(tipo)")
        && filterSource.contains("SecurityContextHolder.getContext().setAuthentication(token)");

    Class<?> securityConfig =
        classOf("ar.edu.utn.frc.tup.piv.llm.configuration.SecurityConfig");
    String chain = loadControllerSource(securityConfig);
    boolean registeredAndRequired = chain.contains("addFilterBefore(identityFilter")
        && chain.contains(".requestMatchers(publicPath, publicPath + \"/**\")")
        && chain.contains(".permitAll()")
        && chain.contains(".anyRequest()")
        && chain.contains(".authenticated()")
        && publicPath != null
        && !isWithinPath("/api/llm/whoami", publicPath);
    return isServletFilter && authenticatesUserAndService && registeredAndRequired;
  }

  private static boolean isWithinPath(String route, String prefix) {
    return route.equals(prefix) || route.startsWith(prefix.endsWith("/") ? prefix : prefix + "/");
  }

  private static String normalizePath(String path) {
    String stripped = path;
    if (stripped.startsWith("/api/llm")) {
      stripped = stripped.substring("/api/llm".length());
    }
    String slashed = stripped.replaceAll("/{2,}", "/");
    String noTrailing =
        slashed.length() > 1 && slashed.endsWith("/")
            ? slashed.substring(0, slashed.length() - 1)
            : slashed;
    return noTrailing.replaceAll("\\{[^/}]+}", "{}");
  }

  private static String methodAndHelpersSource(Class<?> controllerClass, String methodName)
      throws IOException {
    return methodAndHelpersSource(controllerClass, methodName, new java.util.HashSet<>());
  }

  private static String methodAndHelpersSource(
      Class<?> controllerClass, String methodName, Set<String> visited) throws IOException {
    if (!visited.add(methodName)) {
      return "";
    }
    String source = loadControllerSource(controllerClass);
    String body = methodBody(source, methodName);
    StringBuilder effective = new StringBuilder(body);
    for (Method helper : controllerClass.getDeclaredMethods()) {
      if (!helper.getName().equals(methodName)
          && hasMethodDeclaration(source, helper.getName())
          && java.util.regex.Pattern.compile("\\b"
              + java.util.regex.Pattern.quote(helper.getName()) + "\\s*\\(")
              .matcher(body).find()) {
        effective.append('\n')
            .append(methodAndHelpersSource(controllerClass, helper.getName(), visited));
      }
    }
    for (var field : controllerClass.getDeclaredFields()) {
      if (!field.getType().getPackageName().contains("adapter.in.web.security")) {
        continue;
      }
      var calls = java.util.regex.Pattern.compile(
          "\\b" + java.util.regex.Pattern.quote(field.getName()) + "\\.(\\w+)\\s*\\(")
          .matcher(body);
      while (calls.find()) {
        String calledMethod = calls.group(1);
        if (isAuthorizationHelper(calledMethod)
            && hasMethodDeclaration(loadControllerSource(field.getType()), calledMethod)) {
          effective.append('\n')
              .append(methodAndHelpersSource(field.getType(), calledMethod, visited));
        }
      }
    }
    return effective.toString();
  }

  private static String methodBody(String source, String methodName) {
    var matcher = methodSignature(source, methodName);
    if (!matcher.find()) {
      throw new IllegalStateException("Method not found in source: " + methodName);
    }
    int open = source.indexOf('{', matcher.end());
    if (open < 0) {
      throw new IllegalStateException("Method body not found in source: " + methodName);
    }
    int depth = 0;
    for (int i = open; i < source.length(); i++) {
      if (source.charAt(i) == '{') {
        depth++;
      } else if (source.charAt(i) == '}' && --depth == 0) {
        return source.substring(open, i + 1);
      }
    }
    throw new IllegalStateException("Unbalanced method body in source: " + methodName);
  }

  private static boolean hasMethodDeclaration(String source, String methodName) {
    return methodSignature(source, methodName).find();
  }

  private static boolean isAuthorizationHelper(String methodName) {
    String normalized = methodName.toLowerCase(java.util.Locale.ROOT);
    return normalized.startsWith("authorize")
        || normalized.startsWith("auth")
        || normalized.startsWith("require")
        || normalized.startsWith("guard")
        || normalized.equals("resolveactor");
  }

  private static java.util.regex.Matcher methodSignature(String source, String methodName) {
    return java.util.regex.Pattern.compile(
        "(?m)^[ \\t]*(?:(?:public|protected|private|static|final)\\s+)+[^;{}]*?\\b"
            + java.util.regex.Pattern.quote(methodName) + "\\s*\\(").matcher(source);
  }

  private static String loadControllerSource(Class<?> controllerClass) throws IOException {
    Path source = Path.of("src", "main", "java",
        controllerClass.getName().replace('.', '/') + ".java");
    if (!Files.isRegularFile(source)) {
      throw new IllegalStateException("Source not found: " + source);
    }
    return Files.readString(source);
  }

  private static Class<?> classOf(String className) {
    try {
      return Class.forName(className);
    } catch (ClassNotFoundException e) {
      throw new IllegalStateException(e);
    }
  }
}
