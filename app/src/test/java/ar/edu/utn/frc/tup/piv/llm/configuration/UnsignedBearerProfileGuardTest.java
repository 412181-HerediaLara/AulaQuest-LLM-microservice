package ar.edu.utn.frc.tup.piv.llm.configuration;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.mock.env.MockEnvironment;

class UnsignedBearerProfileGuardTest {
  @Test
  void allowsExplicitDevelopmentOnly() {
    var environment = new MockEnvironment();
    environment.setActiveProfiles("dev", "workbench");
    assertThatCode(() -> new UnsignedBearerProfileGuard(environment, true))
        .doesNotThrowAnyException();
  }

  @Test
  void rejectsDefaultTestAndProductionIncludingMixedProfiles() {
    for (String[] profiles : new String[][] {{}, {"test"}, {"prod"}, {"dev", "prod"}}) {
      var environment = new MockEnvironment();
      environment.setActiveProfiles(profiles);
      assertThatThrownBy(() -> new UnsignedBearerProfileGuard(environment, true))
          .isInstanceOf(IllegalStateException.class)
          .hasMessageContaining("requires dev without prod");
      assertThatCode(() -> new UnsignedBearerProfileGuard(environment, false))
          .doesNotThrowAnyException();
    }
  }

  @Test
  void actualConfigurationCannotEnableBypassInProduction() {
    new ApplicationContextRunner().withUserConfiguration(UnsignedBearerProfileGuard.class)
        .withPropertyValues("spring.profiles.active=dev,prod",
            "app.security.trust-unsigned-bearer=true")
        .run(context -> org.assertj.core.api.Assertions.assertThat(context).hasFailed());
  }
}
