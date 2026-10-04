package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.UncheckedIOException;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;

class RagChunkingPropertiesTest {

  private final ApplicationContextRunner runner =
      new ApplicationContextRunner()
          .withUserConfiguration(BindingConfiguration.class)
          .withInitializer(loadChunkingTestYaml());

  @Test
  void testDefaults() {
    RagChunkingProperties props = new RagChunkingProperties(null, null, null);
    assertThat(props.size()).isEqualTo(1000);
    assertThat(props.overlap()).isEqualTo(200);
    assertThat(props.minSize()).isEqualTo(100);
  }

  @Test
  void testExplicitValues() {
    RagChunkingProperties props = new RagChunkingProperties(500, 50, 20);
    assertThat(props.size()).isEqualTo(500);
    assertThat(props.overlap()).isEqualTo(50);
    assertThat(props.minSize()).isEqualTo(20);
  }

  @Test
  void bindsTheChunkingValuesDeclaredInATestYamlFile() {
    runner.run(
        context -> {
          RagChunkingProperties props = context.getBean(RagChunkingProperties.class);
          assertThat(props.size()).isEqualTo(1500);
          assertThat(props.overlap()).isEqualTo(150);
          assertThat(props.minSize()).isEqualTo(75);
        });
  }

  @Test
  void rejectsNonPositiveSize() {
    assertThatThrownBy(() -> new RagChunkingProperties(0, 0, 0))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("size");
  }

  @Test
  void rejectsNegativeOverlap() {
    assertThatThrownBy(() -> new RagChunkingProperties(1000, -1, 100))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("overlap");
  }

  @Test
  void rejectsNegativeMinSize() {
    assertThatThrownBy(() -> new RagChunkingProperties(1000, 200, -1))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("minSize");
  }

  @Test
  void rejectsOverlapNotSmallerThanSize() {
    assertThatThrownBy(() -> new RagChunkingProperties(100, 100, 10))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("estrictamente");
  }

  private static ApplicationContextInitializer<ConfigurableApplicationContext> loadChunkingTestYaml() {
    return context -> {
      try {
        new YamlPropertySourceLoader()
            .load("application-chunking-test", new ClassPathResource("application-chunking-test.yml"))
            .forEach(source -> context.getEnvironment().getPropertySources().addFirst(source));
      } catch (IOException e) {
        throw new UncheckedIOException(e);
      }
    };
  }

  @Configuration(proxyBeanMethods = false)
  @EnableConfigurationProperties(RagChunkingProperties.class)
  static class BindingConfiguration {}
}
