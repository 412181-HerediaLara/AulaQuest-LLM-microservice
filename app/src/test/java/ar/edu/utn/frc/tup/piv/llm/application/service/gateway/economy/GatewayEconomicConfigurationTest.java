package ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.GatewayEconomicPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.LogicalBalanceFloorPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.IndividualBudgetConfiguration;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class GatewayEconomicConfigurationTest {
  @Test
  void defaultsStartWithoutPoliciesAndWithoutAdmittingOrReadingBalances() {
    new ApplicationContextRunner().withUserConfiguration(GatewayEconomicSettings.class, GatewayEconomicReadiness.class,
        IndividualBudgetConfiguration.class)
        .run(context -> {
          assertThat(context).hasNotFailed();
          var settings = context.getBean(GatewayEconomicSettings.class);
          assertThat(settings.charging()).isFalse();
          assertThat(settings.protection()).isFalse();
          assertThat(settings.enabled(ModelFunction.TUTOR)).isFalse();
          var floors = mock(LogicalBalanceFloorPort.class);
          var guard = new LogicalBalanceGuard(floors, settings);
          assertThat(guard.students(UUID.randomUUID())).isEmpty();
          assertThat(guard.course(UUID.randomUUID())).isZero();
          verifyNoInteractions(floors);
        });
  }

  @Test
  void activationWithoutAConfiguredPolicyFailsAtStartupNotEveryTutorTurn() {
    new ApplicationContextRunner().withUserConfiguration(GatewayEconomicSettings.class, GatewayEconomicReadiness.class,
        IndividualBudgetConfiguration.class)
        .withPropertyValues("llm.gateway.economy.observation-enabled=true", "llm.gateway.economy.charging-enabled=true",
            "llm.gateway.economy.balance-protection-enabled=true", "llm.gateway.economy.enabled-functions=TUTOR")
        .run(context -> {
          assertThat(context).hasFailed();
          assertThat(context.getStartupFailure()).isInstanceOf(IllegalStateException.class).hasMessage(
              "charging-enabled requiere exactamente una política preparada para TUTOR");
        });
  }

  @Test
  void staticCombinationsAndUnknownFunctionHaveActionableErrors() {
    assertThatThrownBy(() -> new GatewayEconomicSettings(false, true, "TUTOR", true))
        .hasMessageContaining("observación");
    assertThatThrownBy(() -> new GatewayEconomicSettings(true, true, "TUTOR", false))
        .hasMessageContaining("balance-protection-enabled");
    assertThatThrownBy(() -> new GatewayEconomicSettings(false, false, "typo", false))
        .hasMessageContaining("enabled-functions");
    for (String functions : List.of("", "EVALUATOR")) {
      var readiness = new GatewayEconomicReadiness(new GatewayEconomicSettings(true, true, functions, true), List.of());
      assertThatThrownBy(readiness::afterSingletonsInstantiated).hasMessageContaining("consumidores lógicos");
    }
  }

  @Test
  void exactlyOneExplicitlyPreparedPolicyIsRequiredAndDoesNotResolveCommercialTermsAtStartup() {
    var policy = mock(GatewayEconomicPolicyPort.class);
    when(policy.supportedFunctions()).thenReturn(Set.of(ModelFunction.TUTOR));
    var settings = new GatewayEconomicSettings(true, true, "TUTOR", true);
    assertThatCode(() -> new GatewayEconomicReadiness(settings, List.of(policy)).afterSingletonsInstantiated())
        .doesNotThrowAnyException();
    assertThatThrownBy(() -> new GatewayEconomicReadiness(settings, List.of(policy, policy)).afterSingletonsInstantiated())
        .hasMessageContaining("exactamente una política");
    verify(policy, never()).resolve(any());
    assertThat(((GatewayEconomicPolicyPort) request -> java.util.Optional.empty()).supportedFunctions()).isEmpty();
  }

  @Test
  void disablingNewAdmissionsDoesNotDisableExplicitProtectionOfExistingCommitments() {
    var floors = mock(LogicalBalanceFloorPort.class);
    UUID course = UUID.randomUUID();
    UUID student = UUID.randomUUID();
    when(floors.students(course)).thenReturn(Map.of(student, BigDecimal.ONE));
    when(floors.course(course)).thenReturn(BigDecimal.TEN);
    var guard = new LogicalBalanceGuard(floors, new GatewayEconomicSettings(false, false, "", true));
    assertThat(guard.students(course)).containsEntry(student, BigDecimal.ONE);
    assertThat(guard.course(course)).isEqualByComparingTo(BigDecimal.TEN);
  }
}
