package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.lang.reflect.RecordComponent;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Walks every handler that targets a course cohort and fails if one could reach
 * a delegated service without the person-permission check.
 *
 * <p>{@code GoldenSetAuthorization.require()} only adds that check when the URI
 * has {@code /courses/} or a {@code course_cohort_id} query parameter, and
 * {@code DelegatedCoursePermission} does nothing on a handler without
 * {@code @RequirePermission}. A course route is therefore safe only if it
 * declares its permission AND either matches that detection or calls a
 * {@code CourseAuthorization} guard that receives the course id explicitly
 * (all of them end in {@code requireDelegatedPermission}).
 */
class CourseRouteDelegationCoverageTest {
  private static final String BASE_PACKAGE = "ar.edu.utn.frc.tup.piv.llm";

  /** Names under which a handler receives the course cohort. */
  private static final Pattern COURSE_NAME = Pattern.compile(
      "(?i)course_?(cohort_?)?id|cohort_?id");

  /** CourseAuthorization guards that take the course id and run the delegated check. */
  private static final String AUTONOMOUS_AUTHORING =
      "M2M autónomo de Desafíos (AuthoringGatewayAuthorization): sin código de permiso en el catálogo";
  private static final String HUMAN_ONLY_PRESETS =
      "solo personas (requirePermittedUser): un servicio se rechaza y course_id es un filtro opcional";

  private static final List<String> EXPLICIT_COURSE_GUARDS = List.of(
      "requireCourseManager", "requireCourseEditor", "requireCourseAiAdmin", "requireCourseTeacher",
      "requireGenerationTeacher", "requireCourseMutation", "requireRagParticipant",
      "requireDelegatedPermission");

  /** Course routes outside the delegated-course mechanism, each with its reason.
   * A new route never lands here silently: the walk fails until it is guarded or
   * listed, and a listed route that disappears fails too. */
  private static final Map<String, String> OUTSIDE_DELEGATION = Map.of(
      "StudentKeyModeController#mode",
          "M2M de Practical (rol MS y scope llm.assistant.step); la dueña la valida CourseOrganizationAuthorization",
      "AuthoringRequestController#create", AUTONOMOUS_AUTHORING,
      "AuthoringRequestController#status", AUTONOMOUS_AUTHORING,
      "AuthoringRequestController#changeSet", AUTONOMOUS_AUTHORING,
      "AgentMentionController#handleMention",
          "AgentGatewayAuthorization decide por el rol del emisor; no usa GoldenSetAuthorization.require()",
      "ConversationController#create",
          "puente de alumno delegado (requireLearner): la persona es el alumno del cuerpo",
      "EvaluationPresetController#get", HUMAN_ONLY_PRESETS,
      "EvaluationPresetController#list", HUMAN_ONLY_PRESETS);

  private static final List<CourseRoute> ROUTES = new ArrayList<>();
  private static final Set<String> LISTED = new HashSet<>();

  @BeforeAll
  static void collectCourseRoutes() {
    StandardEnvironment env = new StandardEnvironment();
    env.getPropertySources().addFirst(new MapPropertySource("test", Map.of(
        "app.api.private-path", "/api/llm",
        "app.api.public-path", "/api/llm/public",
        "llm.generator.jobs.enabled", "true")));
    var scanner = new ClassPathScanningCandidateComponentProvider(false);
    scanner.setEnvironment(env);
    scanner.addIncludeFilter(new AnnotationTypeFilter(RestController.class));
    for (BeanDefinition definition : scanner.findCandidateComponents(BASE_PACKAGE)) {
      Class<?> controller = classOf(definition.getBeanClassName());
      RequestMapping classMapping = AnnotatedElementUtils.findMergedAnnotation(controller, RequestMapping.class);
      String base = classMapping == null || classMapping.path().length == 0
          ? "" : env.resolvePlaceholders(classMapping.path()[0]);
      for (Method method : controller.getDeclaredMethods()) {
        RequestMapping mapping = AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class);
        if (mapping == null) {
          continue;
        }
        String path = base + (mapping.path().length == 0 ? "" : env.resolvePlaceholders(mapping.path()[0]));
        boolean inUri = path.contains("/courses/") || hasCourseQueryParameter(method);
        boolean outside = OUTSIDE_DELEGATION.containsKey(controller.getSimpleName() + "#" + method.getName());
        if ((inUri || takesCourseElsewhere(method)) && !outside) {
          ROUTES.add(new CourseRoute(controller, method, path, inUri));
        }
        if (outside && (inUri || takesCourseElsewhere(method))) {
          LISTED.add(controller.getSimpleName() + "#" + method.getName());
        }
      }
    }
  }

  @Test
  void theWalkFindsTheCourseRoutes() {
    assertThat(ROUTES).as("rutas de curso detectadas").hasSizeGreaterThan(50);
    assertThat(ROUTES).as("al menos una ruta lleva el curso fuera de la URI")
        .anyMatch(route -> !route.inUri());
  }

  @Test
  void everyListedExceptionIsStillACourseRoute() {
    assertThat(LISTED).as("excepciones que ya no existen o dejaron de ser rutas de curso")
        .containsExactlyInAnyOrderElementsOf(OUTSIDE_DELEGATION.keySet());
  }

  @Test
  void everyCourseRouteDeclaresThePermissionTheDelegatedCheckEvaluates() {
    List<String> undeclared = ROUTES.stream()
        .filter(route -> AnnotatedElementUtils.findMergedAnnotation(route.method(), RequirePermission.class) == null)
        .map(CourseRoute::name)
        .toList();
    assertThat(undeclared)
        .as("una ruta de curso sin @RequirePermission saltea el permiso de la persona delegada")
        .isEmpty();
  }

  @Test
  void everyCourseRouteOutsideTheUriDetectionCallsAnExplicitCourseGuard() throws IOException {
    List<String> unchecked = new ArrayList<>();
    for (CourseRoute route : ROUTES) {
      if (route.inUri()) {
        continue;
      }
      String source = methodAndHelpersSource(route.controller(), route.method().getName(), new HashSet<>());
      if (EXPLICIT_COURSE_GUARDS.stream().noneMatch(source::contains)) {
        unchecked.add(route.name());
      }
    }
    assertThat(unchecked)
        .as("ruta con el curso en el cuerpo o en otra variable que no llama a una guarda explícita de curso")
        .isEmpty();
  }

  private static boolean hasCourseQueryParameter(Method method) {
    for (Parameter parameter : method.getParameters()) {
      RequestParam param = parameter.getAnnotation(RequestParam.class);
      if (param != null && "course_cohort_id".equals(name(param.value(), param.name(), parameter))) {
        return true;
      }
    }
    return false;
  }

  private static boolean takesCourseElsewhere(Method method) {
    for (Parameter parameter : method.getParameters()) {
      PathVariable variable = parameter.getAnnotation(PathVariable.class);
      RequestParam param = parameter.getAnnotation(RequestParam.class);
      if (variable != null && COURSE_NAME.matcher(name(variable.value(), variable.name(), parameter)).matches()
          || param != null && COURSE_NAME.matcher(name(param.value(), param.name(), parameter)).matches()
          || parameter.isAnnotationPresent(RequestBody.class) && bodyCarriesCourse(parameter.getType())) {
        return true;
      }
    }
    return false;
  }

  private static boolean bodyCarriesCourse(Class<?> type) {
    RecordComponent[] components = type.getRecordComponents();
    if (components == null) {
      return false;
    }
    for (RecordComponent component : components) {
      JsonProperty json = component.getAnnotation(JsonProperty.class);
      String wire = json == null || json.value().isEmpty() ? component.getName() : json.value();
      if (COURSE_NAME.matcher(component.getName()).matches() || COURSE_NAME.matcher(wire).matches()) {
        return true;
      }
    }
    return false;
  }

  private static String name(String value, String alias, Parameter parameter) {
    if (!value.isEmpty()) {
      return value;
    }
    return alias.isEmpty() ? parameter.getName() : alias;
  }

  private static String methodAndHelpersSource(Class<?> controller, String methodName, Set<String> visited)
      throws IOException {
    if (!visited.add(methodName)) {
      return "";
    }
    String source = Files.readString(Path.of("src", "main", "java",
        controller.getName().replace('.', '/') + ".java"));
    String body = methodBody(source, methodName);
    StringBuilder effective = new StringBuilder(body);
    for (Method helper : controller.getDeclaredMethods()) {
      if (!helper.getName().equals(methodName) && signature(source, helper.getName()).find()
          && Pattern.compile("\\b" + Pattern.quote(helper.getName()) + "\\s*\\(").matcher(body).find()) {
        effective.append('\n').append(methodAndHelpersSource(controller, helper.getName(), visited));
      }
    }
    return effective.toString();
  }

  private static String methodBody(String source, String methodName) {
    Matcher matcher = signature(source, methodName);
    if (!matcher.find()) {
      throw new IllegalStateException("Method not found in source: " + methodName);
    }
    int open = source.indexOf('{', matcher.end());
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

  private static Matcher signature(String source, String methodName) {
    return Pattern.compile("(?m)^[ \\t]*(?:(?:public|protected|private|static|final)\\s+)+[^;{}]*?\\b"
        + Pattern.quote(methodName) + "\\s*\\(").matcher(source);
  }

  private static Class<?> classOf(String className) {
    try {
      return Class.forName(className);
    } catch (ClassNotFoundException e) {
      throw new IllegalStateException(e);
    }
  }

  private record CourseRoute(Class<?> controller, Method method, String path, boolean inUri) {
    String name() {
      return controller.getSimpleName() + "#" + method.getName() + " " + path;
    }
  }
}
