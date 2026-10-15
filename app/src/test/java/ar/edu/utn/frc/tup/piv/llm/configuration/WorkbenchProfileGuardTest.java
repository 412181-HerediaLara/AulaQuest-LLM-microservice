package ar.edu.utn.frc.tup.piv.llm.configuration;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

class WorkbenchProfileGuardTest {
  @Test
  void allowsWorkbenchOnlyWithDevProfile() {
    var environment = new MockEnvironment();
    environment.setActiveProfiles("dev", "workbench");

    assertThatCode(() -> new WorkbenchProfileGuard(environment, true)).doesNotThrowAnyException();
  }

  @Test
  void refusesWorkbenchWithDefaultOrProductionProfiles() {
    assertThatThrownBy(() -> new WorkbenchProfileGuard(new MockEnvironment(), true))
        .isInstanceOf(IllegalStateException.class);
    var production = new MockEnvironment();
    production.setActiveProfiles("default");
    assertThatThrownBy(() -> new WorkbenchProfileGuard(production, true))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void disabledWorkbenchIsSafeForDemoProfiles() {
    for (String profile : new String[] {"demo", "local-demo"}) {
      var environment = new MockEnvironment();
      environment.setActiveProfiles(profile);
      assertThatCode(() -> new WorkbenchProfileGuard(environment, false)).doesNotThrowAnyException();
    }
  }
}
