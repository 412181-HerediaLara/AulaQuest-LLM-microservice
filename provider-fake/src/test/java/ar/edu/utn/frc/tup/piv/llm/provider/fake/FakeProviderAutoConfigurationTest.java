package ar.edu.utn.frc.tup.piv.llm.provider.fake;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.AiProviderAdapter;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class FakeProviderAutoConfigurationTest {
  private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
      .withConfiguration(AutoConfigurations.of(FakeAutoConfiguration.class))
      .withBean(ObjectMapper.class, ObjectMapper::new);

  @Test
  void registersFakeProviderWhenTestProfileAndPropertyAreEnabled() {
    contextRunner
        .withPropertyValues("spring.profiles.active=test", "llm.provider.fake.enabled=true")
        .run(context -> {
          assertThat(context).hasSingleBean(AiProviderAdapter.class);
          assertThat(context.getBean(AiProviderAdapter.class).descriptor().key()).isEqualTo("fake");
        });
  }

  @Test
  void doesNotRegisterFakeProviderByDefault() {
    contextRunner.run(context -> assertThat(context).doesNotHaveBean(AiProviderAdapter.class));
  }

  @Test
  void doesNotRegisterFakeProviderWhenPropertyIsEnabledOutsideDevOrTest() {
    contextRunner
        .withPropertyValues("llm.provider.fake.enabled=true")
        .run(context -> assertThat(context).doesNotHaveBean(AiProviderAdapter.class));
  }
}
