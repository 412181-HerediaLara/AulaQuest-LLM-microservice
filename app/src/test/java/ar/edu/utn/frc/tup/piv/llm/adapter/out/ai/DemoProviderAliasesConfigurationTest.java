package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import static org.assertj.core.api.Assertions.assertThat;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayPolicy;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayProperties;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.ProviderBreakers;
import ar.edu.utn.frc.tup.piv.llm.provider.openai.OpenAiCompatibleAutoConfiguration;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.AiProviderAdapter;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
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
  void demoAliasesDelegateTheOpenAiModerationOnlyRegistrationRules() {
    providers.withPropertyValues("spring.profiles.active=local-demo").run(context -> {
      var registry = registry(context.getBeansOfType(AiProviderAdapter.class));
      var openAi = Map.of("baseUrl", "https://api.openai.com/v1");

      for (String providerKey : new String[] {DEMO_A, DEMO_B, DEMO_C}) {
        assertThat(registry.required(providerKey).isRegistrable(openAi, "omni-moderation-latest")).isTrue();
        assertThat(registry.required(providerKey).isRegistrable(openAi, "gpt-4o-mini")).isFalse();
        assertThat(registry.required(providerKey).registersEmbeddings(openAi)).isFalse();
        assertThat(registry.required(providerKey).registersEmbeddings(
            Map.of("baseUrl", "https://api.groq.com/openai/v1"))).isTrue();
      }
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
  void aliasesDelegateOpenAiCompatibleInvocationWithTheirOwnCredentialKey() throws IOException {
    List<String> authorizationHeaders = new CopyOnWriteArrayList<>();
    HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/v1/chat/completions", exchange -> {
      authorizationHeaders.add(exchange.getRequestHeaders().getFirst("Authorization"));
      exchange.getRequestBody().readAllBytes();
      byte[] response = "{\"choices\":[{\"message\":{\"content\":\"respuesta demo\"}}]}"
          .getBytes(StandardCharsets.UTF_8);
      exchange.getResponseHeaders().add("Content-Type", "application/json");
      exchange.sendResponseHeaders(200, response.length);
      exchange.getResponseBody().write(response);
      exchange.close();
    });
    server.start();
    try {
      providers.withPropertyValues("spring.profiles.active=local-demo").run(context -> {
        var registry = registry(context.getBeansOfType(AiProviderAdapter.class));
        for (String providerKey : new String[] {DEMO_A, DEMO_B, DEMO_C}) {
          var credential = credential(providerKey, server.getAddress().getPort());
          var reply = registry.required(providerKey).invoke(credential, invocation());
          assertThat(reply.text()).isEqualTo("respuesta demo");
          assertThat(reply.usageReported()).isFalse();
          assertThat(reply.reportedUsage().inputTokens()).isNull();
          assertThat(reply.reportedUsage().outputTokens()).isNull();
        }
      });
    } finally {
      server.stop(0);
    }
    assertThat(authorizationHeaders).containsExactly(
        "Bearer dummy-local-key", "Bearer dummy-local-key", "Bearer dummy-local-key");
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
    // El perfil local-demo admite proveedores en 127.0.0.1 (application-local-demo.yml).
    return new ProviderRegistry(adapters.values().stream().toList(), new ProviderEndpointGuard(true));
  }

  private static ProviderCredentialMaterial credential(String providerKey, int port) {
    return new ProviderCredentialMaterial(
        providerKey,
        Map.of("baseUrl", "http://127.0.0.1:" + port),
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
