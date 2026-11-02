package ar.edu.utn.frc.tup.piv.llm.configuration;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.p4.authz.AuthzAutoConfiguration;
import ar.edu.utn.frc.tup.p4.authz.AuthzProperties;
import ar.edu.utn.frc.tup.p4.authz.PermissionSource;
import ar.edu.utn.frc.tup.p4.authz.ServiceTokenProvider;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

class AuthzIntegrationConfigurationTest {

  @Test
  void startsWithBootThreeJacksonTwoAndPermissionsDisabledByDefault() {
    new WebApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(AuthzAutoConfiguration.class))
        .withUserConfiguration(
            AuthzIntegrationConfiguration.class, RestClientBuilderConfiguration.class)
        .run(
            context -> {
              assertThat(context).hasNotFailed();
              assertThat(context).hasSingleBean(PermissionSource.class);
              assertThat(context.getBean(AuthzProperties.class).getMode())
                  .isEqualTo(AuthzProperties.Mode.OFF);
            });
  }

  @Configuration(proxyBeanMethods = false)
  static class RestClientBuilderConfiguration {
    @Bean
    RestClient.Builder restClientBuilder() {
      return RestClient.builder();
    }

    @Bean
    ServiceTokenProvider serviceTokenProvider() {
      return (audience, scopes, onBehalfOf, organizationId) -> "test-token";
    }
  }
}
