package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayPolicy;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayProperties;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.ProviderBreakers;
import ar.edu.utn.frc.tup.piv.llm.provider.openai.OpenAiCompatibleAutoConfiguration;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.AiProviderAdapter;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.model.openai.OpenAiChatModel;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

/** Cobertura del soporte exclusivo del perfil demo para la futura UI local de failover. */
class DemoProviderAliasesConfigurationTest {
  private static final String DEMO_A = "demo-a";
  private static final String DEMO_B = "demo-b";
  private static final String DEMO_C = "demo-c";

  private final ApplicationContextRunner providers = new ApplicationContextRunner()
      .withBean(ObjectMapper.class, ObjectMapper::new)
      .withConfiguration(AutoConfigurations.of(OpenAiCompatibleAutoConfiguration.class));

  @Test
  void demoProfileRegistersThreeIndependentAliases() {
    providers.withPropertyValues("spring.profiles.active=local-demo").run(context -> {
      var registry = registry(context.getBeansOfType(AiProviderAdapter.class));

      assertThat(registry.descriptors())
          .extracting(descriptor -> descriptor.key())
          .contains(DEMO_A, DEMO_B, DEMO_C, "openai-compatible");
      assertThat(registry.required(DEMO_A)).isNotSameAs(registry.required(DEMO_B));
      assertThat(registry.required(DEMO_B)).isNotSameAs(registry.required(DEMO_C));
    });
  }

  @Test
  void regularProfileDoesNotRegisterDemoAliases() {
    providers.run(context -> {
      var registry = registry(context.getBeansOfType(AiProviderAdapter.class));

      assertThat(registry.isInstalled(DEMO_A)).isFalse();
      assertThat(registry.isInstalled(DEMO_B)).isFalse();
      assertThat(registry.isInstalled(DEMO_C)).isFalse();
    });
  }

  @Test
  void aliasesDelegateOpenAiCompatibleInvocationWithTheirOwnCredentialKey() {
    try (var sdk = mockStatic(OpenAiChatModel.class)) {
      var builder = mock(OpenAiChatModel.OpenAiChatModelBuilder.class, RETURNS_SELF);
      var model = mock(OpenAiChatModel.class);
      sdk.when(OpenAiChatModel::builder).thenReturn(builder);
      when(builder.build()).thenReturn(model);
      when(model.chat(anyString())).thenReturn("respuesta demo");

      providers.withPropertyValues("spring.profiles.active=local-demo").run(context -> {
        var registry = registry(context.getBeansOfType(AiProviderAdapter.class));
        for (String providerKey : new String[] {DEMO_A, DEMO_B, DEMO_C}) {
          assertThat(registry.required(providerKey).invoke(credential(providerKey), invocation()).text())
              .isEqualTo("respuesta demo");
        }
      });

      verify(builder, times(3)).baseUrl("http://127.0.0.1:9876/v1");
      verify(builder, times(3)).apiKey("dummy-local-key");
      verify(model, times(3)).chat("pregunta demo");
    }
  }

  @Test
  void providerKeysKeepBreakersIndependentAndLocalDemoOverridesAreBindable() {
    var defaults = new GatewayProperties().policy();
    assertThat(defaults.breakerMinCalls()).isEqualTo(5);
    assertThat(defaults.breakerFailureRate()).isEqualTo(50.0F);
    assertThat(defaults.breakerOpenWait()).isEqualTo(Duration.ofSeconds(30));

    new ApplicationContextRunner()
        .withInitializer(new ConfigDataApplicationContextInitializer())
        .withUserConfiguration(GatewayPropertiesConfiguration.class)
        .withPropertyValues("spring.profiles.active=local-demo")
        .run(context -> {
          GatewayPolicy policy = context.getBean(GatewayProperties.class).policy();
          var breakers = new ProviderBreakers(policy);

          assertThat(policy.breakerMinCalls()).isEqualTo(2);
          assertThat(policy.breakerOpenWait()).isEqualTo(Duration.ofSeconds(5));
          assertThat(breakers.of(DEMO_A)).isNotSameAs(breakers.of(DEMO_B));
          assertThat(breakers.of(DEMO_B)).isNotSameAs(breakers.of(DEMO_C));
        });

    new ApplicationContextRunner()
        .withInitializer(new ConfigDataApplicationContextInitializer())
        .withUserConfiguration(GatewayPropertiesConfiguration.class)
        .withPropertyValues(
            "spring.profiles.active=local-demo",
            "llm.gateway.resilience.breaker-min-calls=3",
            "llm.gateway.resilience.breaker-open-wait-s=7")
        .run(context -> {
          GatewayPolicy policy = context.getBean(GatewayProperties.class).policy();

          assertThat(policy.breakerMinCalls()).isEqualTo(3);
          assertThat(policy.breakerOpenWait()).isEqualTo(Duration.ofSeconds(7));
        });
  }

  private static ProviderRegistry registry(Map<String, AiProviderAdapter> adapters) {
    return new ProviderRegistry(adapters.values().stream().toList());
  }

  private static ProviderCredentialMaterial credential(String providerKey) {
    return new ProviderCredentialMaterial(
        providerKey,
        Map.of("baseUrl", "http://127.0.0.1:9876"),
        Map.of("apiKey", "dummy-local-key"));
  }

  private static ProviderInvocation invocation() {
    return new ProviderInvocation(
        "demo-model",
        "pregunta demo",
        new InferenceSettings("demo", null, null, null, null, false, 32),
        Duration.ofSeconds(1));
  }

  @Configuration(proxyBeanMethods = false)
  @EnableConfigurationProperties(GatewayProperties.class)
  static class GatewayPropertiesConfiguration { }
}
