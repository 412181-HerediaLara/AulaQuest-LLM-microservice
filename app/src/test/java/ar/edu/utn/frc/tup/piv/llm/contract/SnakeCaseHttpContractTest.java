package ar.edu.utn.frc.tup.piv.llm.contract;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.contract.SnakeCaseHttpContractAnalyzer.AnalysisResult;
import java.io.IOException;
import java.lang.reflect.Modifier;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.classreading.MetadataReader;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.web.bind.annotation.RestController;

/**
 * Guards the HTTP wire convention for every {@code @RestController} under {@code
 * ar.edu.utn.frc.tup.piv.llm}: every Jackson-effective property reachable from a request body or a
 * resolved return type must be snake_case, and no internal type ({@code domain}, {@code
 * application}, {@code adapter.out.persistence} or a {@code provider-*} module) may reach the wire.
 *
 * <p>This guard is the migration scoreboard: it is expected to be RED until the boundary units
 * replace the internal types and annotate the DTOs. Filter it with {@code
 * -DsnakeGuard.controllers=ClaseA,ClaseB} while working on a single unit. The inventory is always
 * written to {@code app/target/snake-guard/inventory.md}.
 *
 * <p>Limit: dynamic structures ({@code Map<String,Object>}, {@code ObjectNode}, {@code JsonNode},
 * {@code ProblemDetail} extensions) cannot be verified statically, so their wire keys need
 * exact-key tests such as {@code PresetDetailResponseTest}, {@code
 * ModerationRetentionPolicyControllerTest} and {@code IdempotentReplayWireTest}.
 */
class SnakeCaseHttpContractTest {

  private static final String BASE_PACKAGE = "ar.edu.utn.frc.tup.piv.llm";
  private static final String FIXTURE_PREFIX = BASE_PACKAGE + ".contract.fixtures";
  private static final int PRINTED_VIOLATIONS = 40;

  @Test
  void every_http_wire_name_is_snake_case_and_no_internal_type_leaks() throws Exception {
    List<Class<?>> controllers = discoverControllers();
    Set<String> allowedControllers = allowedControllers();
    if (!allowedControllers.isEmpty()) {
      controllers.removeIf(controller -> !allowedControllers.contains(controller.getSimpleName()));
    }

    AnalysisResult result = new SnakeCaseHttpContractAnalyzer().analyze(controllers);

    Path inventory = Path.of(
        System.getProperty("user.dir"), "target", "snake-guard", "inventory.md");
    new SnakeCaseHttpContractAnalyzer().writeInventory(inventory, result);
    System.out.println("snake-guard inventory -> " + inventory.toAbsolutePath());

    assertThat(controllers).as("discovered @RestController classes").isNotEmpty();

    printViolations(result.violations());

    assertThat(result.violations())
        .as("HTTP wire names that are not snake_case, or internal types that leak to the wire")
        .isEmpty();
  }

  private static List<Class<?>> discoverControllers() throws ClassNotFoundException {
    AnnotationTypeFilter restControllerFilter = new AnnotationTypeFilter(RestController.class);
    // Bypass the provider's @Conditional evaluation: controllers gated by @ConditionalOnProperty
    // (or custom conditional annotations) are part of the HTTP surface and must be guarded too.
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

  private static Set<String> allowedControllers() {
    String filter = System.getProperty("snakeGuard.controllers");
    if (filter == null || filter.isBlank()) {
      return Set.of();
    }
    Set<String> allowed = new LinkedHashSet<>();
    Arrays.stream(filter.split(","))
        .map(String::trim)
        .filter(name -> !name.isEmpty())
        .forEach(allowed::add);
    return allowed;
  }

  private static void printViolations(List<String> violations) {
    System.out.println("snake-guard violations: " + violations.size());
    violations.stream().limit(PRINTED_VIOLATIONS).forEach(System.out::println);
  }
}
