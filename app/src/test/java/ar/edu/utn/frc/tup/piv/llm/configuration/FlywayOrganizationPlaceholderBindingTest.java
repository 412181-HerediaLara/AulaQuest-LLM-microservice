package ar.edu.utn.frc.tup.piv.llm.configuration;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.flyway.FlywayProperties;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;

/** The organization that owns the rows written before V218 reaches Flyway only
 * from {@code EXISTING_DATA_ORGANIZATION_ID}, with no default. The skill warns
 * that {@code SPRING_FLYWAY_PLACEHOLDERS_*} does not bind the placeholder, so
 * the property is declared in application.yml and this test proves it binds. */
class FlywayOrganizationPlaceholderBindingTest {

  private static final String PLACEHOLDER = "existing_data_organization_id";

  @Test
  void theVariableBindsTheMigrationPlaceholder() throws IOException {
    var placeholders = flywayPlaceholders(Map.of("EXISTING_DATA_ORGANIZATION_ID",
        "a0000000-0000-4000-8000-000000000001"));

    assertThat(placeholders).containsEntry(PLACEHOLDER, "a0000000-0000-4000-8000-000000000001");
  }

  @Test
  void withoutTheVariableThePlaceholderHasNoDefault() throws IOException {
    var placeholders = flywayPlaceholders(Map.of());

    assertThat(placeholders).containsEntry(PLACEHOLDER, "${EXISTING_DATA_ORGANIZATION_ID}");
  }

  private static Map<String, String> flywayPlaceholders(Map<String, Object> variables) throws IOException {
    StandardEnvironment environment = new StandardEnvironment();
    environment.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
    environment.getPropertySources().addFirst(new MapPropertySource("variables", variables));
    new YamlPropertySourceLoader().load("application", new ClassPathResource("application.yml"))
        .forEach(environment.getPropertySources()::addLast);
    return Binder.get(environment).bind("spring.flyway", FlywayProperties.class)
        .orElseThrow(IllegalStateException::new)
        .getPlaceholders();
  }
}
