package ar.edu.utn.frc.tup.piv.llm.configuration;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.env.PropertySource;

class WorkbenchCourseTokenConfigurationTest {

  @Test
  void workbenchProfileUsesClientCredentialsWhenTokenEnvironmentVariableIsMissing() throws IOException {
    var propertySources = new YamlPropertySourceLoader()
        .load("workbench", new ClassPathResource("application-workbench.yml"));

    assertThat(find(propertySources, "llm.courses.service-token"))
        .isEqualTo("${LLM_COURSES_SERVICE_TOKEN:}");
  }

  private static Object find(java.util.List<PropertySource<?>> propertySources, String key) {
    return propertySources.stream()
        .map(source -> source.getProperty(key))
        .filter(java.util.Objects::nonNull)
        .findFirst()
        .orElse(null);
  }
}
