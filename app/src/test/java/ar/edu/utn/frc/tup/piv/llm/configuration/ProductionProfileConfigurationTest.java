package ar.edu.utn.frc.tup.piv.llm.configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.DisabledChallengeEnablementAdapter;
import ar.edu.utn.frc.tup.piv.llm.application.MockChallengeEnablementAdapter;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.persistence.ModerationCorpusSeeder;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.persistence.ModerationGoldenSeeder;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.core.io.ClassPathResource;

/** Verifies the production profile's fail-fast configuration contract. */
class ProductionProfileConfigurationTest {

  @Test
  void productionFailsWhenTheDatabaseEnvironmentIsMissing() {
    new ApplicationContextRunner()
        .withInitializer(new ConfigDataApplicationContextInitializer())
        .withUserConfiguration(ProductionDatabasePropertyBinding.class)
        .withPropertyValues("spring.profiles.active=prod")
        .run(
            context -> {
              assertThat(context).hasFailed();
              assertThat(context).getFailure().rootCause().hasMessageContaining("DB_URL");
            });
  }

  @Test
  void productionFailsWhenAnyRequiredEnvironmentVariableIsMissing() {
    var required = requiredVariables();
    // Una variable ya definida en esta máquina no sirve para probar su ausencia.
    int declared = required.size();
    required.values().removeIf(
        name -> System.getenv(name) != null || System.getProperty(name) != null);
    assertThat(declared).isGreaterThan(10);

    new ApplicationContextRunner()
        .withInitializer(new ConfigDataApplicationContextInitializer())
        .withPropertyValues("spring.profiles.active=prod")
        .run(
            context ->
                required.forEach(
                    (key, name) ->
                        assertThatThrownBy(() -> context.getEnvironment().getRequiredProperty(key))
                            .as(key)
                            .hasMessageContaining(name)));
  }

  @Test
  void productionConfigurationHasNoLocalhostNorDefaultSecrets() {
    var yaml = new YamlPropertiesFactoryBean();
    yaml.setResources(new ClassPathResource("application-prod.yml"));
    var properties = yaml.getObject();

    assertThat(properties).isNotNull();
    properties.forEach(
        (key, value) -> {
          String text = String.valueOf(value).toLowerCase(java.util.Locale.ROOT);
          assertThat(text).as(String.valueOf(key)).doesNotContain("localhost", "127.0.0.1");
          boolean secret = String.valueOf(key).matches(".*(password|secret|token|api-key).*");
          if (secret) {
            assertThat(text)
                .as(String.valueOf(key))
                .matches("|\\$\\{[a-z0-9_]+\\}");
          }
        });
  }

  private static java.util.Map<String, String> requiredVariables() {
    var yaml = new YamlPropertiesFactoryBean();
    yaml.setResources(new ClassPathResource("application-prod.yml"));
    var required = new java.util.TreeMap<String, String>();
    yaml.getObject()
        .forEach(
            (key, value) -> {
              var matcher = java.util.regex.Pattern.compile("^\\$\\{([A-Z0-9_]+)}$")
                  .matcher(String.valueOf(value));
              if (matcher.matches()) {
                required.put(String.valueOf(key), matcher.group(1));
              }
            });
    return required;
  }

  @Test
  void productionConfigurationContainsNoFallbackForRequiredEnvironmentValues() {
    YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
    yaml.setResources(new ClassPathResource("application-prod.yml"));
    var properties = yaml.getObject();

    assertThat(properties).isNotNull();
    assertThat(properties.getProperty("spring.datasource.url")).isEqualTo("${DB_URL}");
    assertThat(properties.getProperty("spring.datasource.username")).isEqualTo("${DB_USER}");
    assertThat(properties.getProperty("spring.datasource.password")).isEqualTo("${DB_PASSWORD}");
    assertThat(properties.getProperty("spring.kafka.bootstrap-servers"))
        .isEqualTo("${KAFKA_BOOTSTRAP}");
    assertThat(properties.getProperty("llm.vault.uri")).isEqualTo("${VAULT_ADDR}");
    assertThat(properties.getProperty("eureka.client.service-url.defaultZone"))
        .isEqualTo("${EUREKA_URL}");
    assertThat(properties.getProperty("app.gateway-url")).isEqualTo("${GATEWAY_URL}");
    assertThat(properties.getProperty("app.jwks-url")).isEqualTo("${JWKS_URL}");
    assertThat(properties.getProperty("llm.rag.video.innertube-base-url")).isNull();
    assertThat(properties.getProperty("llm.generator.jobs.enabled"))
        .isEqualTo("${LLM_GENERATOR_JOBS_ENABLED}");
    assertThat(properties.getProperty("llm.generator.jobs.producer")).isEqualTo("real");
    assertThat(properties.getProperty("llm.provider.fake.enabled")).isEqualTo("false");
    assertThat(properties.getProperty("llm.provider.groq.api-key")).isEqualTo("");
    assertThat(properties.getProperty("llm.provider.groq.base-url")).isEqualTo("");
    assertThat(properties.getProperty("llm.provider.groq.model")).isEqualTo("");
    assertThat(properties.getProperty("llm.demo.institutional-calibration.enabled"))
        .isEqualTo("false");
    // Operational switches without secrets stay with the deployment, not with the profile.
    assertThat(properties.getProperty("llm.provider.onnx-local.enabled")).isNull();
    assertThat(properties.getProperty("llm.moderation.fallback.deterministic.enabled")).isNull();
  }

  @Test
  void productionContextExcludesMockAndModerationSeedBeans() {
    new ApplicationContextRunner()
        .withInitializer(new ConfigDataApplicationContextInitializer())
        .withUserConfiguration(
            DisabledChallengeEnablementAdapter.class,
            MockChallengeEnablementAdapter.class,
            FakeGeneratorDemoSeed.class,
            ModerationCorpusSeeder.class,
            ModerationGoldenSeeder.class)
        .withPropertyValues(
            "spring.profiles.active=prod",
            "DB_URL=jdbc:postgresql://db/llm",
            "DB_USER=service",
            "DB_PASSWORD=provided",
            "KAFKA_BOOTSTRAP=kafka:9092",
            "VAULT_ADDR=https://vault.internal",
            "VAULT_CACERT=/run/secrets/vault-ca",
            "LLM_VAULT_ROLE_ID_FILE=/run/secrets/role-id",
            "LLM_VAULT_SECRET_ID_FILE=/run/secrets/secret-id",
            "LLM_VAULT_KV_MOUNT=secret",
            "LLM_VAULT_PATH_PREFIX=service/providers",
            "EUREKA_URL=https://eureka.internal/eureka",
            "GATEWAY_URL=https://gateway.internal",
            "JWKS_URL=https://users.internal/.well-known/jwks.json",
            "APP_CLIENT_ID=llm-service",
            "APP_CLIENT_SECRET=provided",
            "LLM_COURSES_BASE_URL=https://courses.internal",
            "LLM_COURSES_SERVICE_TOKEN=provided",
            "LLM_CHALLENGES_BASE_URL=https://challenges.internal",
            "LLM_USERS_BASE_URL=https://users.internal",
            "LLM_CREDENTIALS_CACHE_TTL=PT5M",
            "LLM_KAFKA_ENABLED=true",
            "LLM_GENERATOR_JOBS_ENABLED=false",
            "LLM_MODERATION_CONTEXTUAL_URL=https://moderation.internal",
            "LLM_MODERATION_OMNI_URL=https://moderation.internal")
        .run(
            context -> {
              assertThat(context).hasNotFailed();
              assertThat(context).doesNotHaveBean(MockChallengeEnablementAdapter.class);
              assertThat(context).doesNotHaveBean(FakeGeneratorDemoSeed.class);
              assertThat(context).doesNotHaveBean(ModerationCorpusSeeder.class);
              assertThat(context).doesNotHaveBean(ModerationGoldenSeeder.class);
              assertThat(context).hasSingleBean(DisabledChallengeEnablementAdapter.class);
            });
  }

  @TestConfiguration(proxyBeanMethods = false)
  @Profile("prod")
  static class ProductionDatabasePropertyBinding {
    @Bean
    Map<String, Object> databaseSettings(Environment environment) {
      return Map.of("url", environment.getRequiredProperty("spring.datasource.url"));
    }
  }
}
