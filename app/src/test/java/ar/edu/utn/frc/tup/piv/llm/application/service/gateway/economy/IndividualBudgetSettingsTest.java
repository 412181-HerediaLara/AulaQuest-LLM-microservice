package ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy;

import ar.edu.utn.frc.tup.piv.llm.configuration.IndividualBudgetSettings;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicMoney;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.HashSet;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IndividualBudgetSettingsTest {
  @Test
  void yamlTokenBoundNamesBindToTheTypedPolicy() {
    var source = new MapConfigurationPropertySource(Map.of(
        "limits.max-input-tokens", "131072",
        "limits.max-output-tokens", "512",
        "limits.token-bound", "MODEL_CONTEXT"));
    var limits = new Binder(source).bind("limits", Bindable.of(IndividualBudgetSettings.TokenLimits.class))
        .orElseThrow(() -> new AssertionError("No se enlazaron los límites"));
    assertEquals(IndividualBudgetSettings.TokenBound.MODEL_CONTEXT, limits.tokenBound());
  }

  @Test
  void activationCopiesItsCohortsAndTheMinimumFitsPersistentAllocationCapacity() {
    UUID course = UUID.randomUUID();
    var selected = new HashSet<>(Set.of(course));
    var activation = new IndividualBudgetSettings.Activation(Instant.EPOCH, "synthetic", selected);
    selected.clear();
    assertTrue(activation.cohorts().contains(course));
    assertThrows(UnsupportedOperationException.class, () -> activation.cohorts().clear());
    assertThrows(IllegalArgumentException.class,
        () -> new IndividualBudgetSettings(null, null, new BigDecimal("100000000"), null, null));
  }

  @Test
  void defaultsAreOffWithoutAProductiveAmount() {
    var settings = new IndividualBudgetSettings(
        null,
        null,
        null,
        new IndividualBudgetSettings.Activation(null, null, null),
        null);
    assertEquals(IndividualBudgetSettings.Mode.OFF, settings.mode());
    assertFalse(settings.enforces(UUID.randomUUID()));
    assertTrue(settings.cohorts().isEmpty());
    assertThrows(IllegalArgumentException.class, () -> new IndividualBudgetSettings(
        IndividualBudgetSettings.Mode.ENFORCE,
        null,
        BigDecimal.ZERO,
        new IndividualBudgetSettings.Activation(null, null, null),
        null));
  }

  @Test
  void enforceRequiresGlobalGatesRecoveryAndNoFixedResolver() {
    UUID course = UUID.randomUUID();
    var price = new IndividualBudgetSettings.PriceBinding(
        UUID.randomUUID(),
        UUID.randomUUID(),
        "a".repeat(64),
        "ai_model_price:" + UUID.randomUUID(),
        new IndividualBudgetSettings.TokenLimits(1000, 512, IndividualBudgetSettings.TokenBound.BYTE_BPE));
    var settings = new IndividualBudgetSettings(
        IndividualBudgetSettings.Mode.ENFORCE,
        new BigDecimal("0.5"),
        BigDecimal.ZERO,
        new IndividualBudgetSettings.Activation(Instant.EPOCH, "synthetic-activation", Set.of(course)),
        List.of(price));
    assertTrue(settings.enforces(course));
    assertFalse(settings.enforces(UUID.randomUUID()));
    var flags = new GatewayEconomicSettings(true, true, ModelFunction.TUTOR.name(), true);
    new GatewayEconomicReadiness(flags, List.of(), settings, true, true).afterSingletonsInstantiated();
    assertThrows(IllegalStateException.class,
        () -> new GatewayEconomicReadiness(flags, List.of(), settings, false, true).afterSingletonsInstantiated());
    assertThrows(IllegalStateException.class,
        () -> new GatewayEconomicReadiness(flags, List.of(), settings, true, false).afterSingletonsInstantiated());
    var off = new GatewayEconomicSettings(true, false, "", false);
    assertThrows(IllegalStateException.class,
        () -> new GatewayEconomicReadiness(off, List.of(), settings, true, true).afterSingletonsInstantiated());
  }

  @Test
  void observationNeverEnablesChargingAndNeedsDurability() {
    var settings = new IndividualBudgetSettings(
        IndividualBudgetSettings.Mode.OBSERVE,
        null,
        null,
        new IndividualBudgetSettings.Activation(null, null, null),
        null);
    var off = new GatewayEconomicSettings(true, false, "", false);
    new GatewayEconomicReadiness(off, List.of(), settings, false, true).afterSingletonsInstantiated();
    assertThrows(IllegalStateException.class,
        () -> new GatewayEconomicReadiness(off, List.of(), settings, false, false).afterSingletonsInstantiated());
    var on = new GatewayEconomicSettings(true, true, "TUTOR", true);
    assertThrows(IllegalStateException.class,
        () -> new GatewayEconomicReadiness(on, List.of(), settings, true, true).afterSingletonsInstantiated());
  }

  @Test
  void moneyPreservesTinyCostsAndSignedAvailableButRejectsInvalidReservations() {
    assertEquals("0.00000001", EconomicMoney.format(EconomicMoney.nonNegative(new BigDecimal("0.00000001"))));
    assertEquals("-0.30000000", EconomicMoney.format(new BigDecimal("-0.3")));
    assertThrows(IllegalArgumentException.class, () -> EconomicMoney.nonNegative(new BigDecimal("-0.01")));
    assertThrows(IllegalArgumentException.class, () -> EconomicMoney.nonNegative(new BigDecimal("0.000000001")));
    assertThrows(IllegalArgumentException.class, () -> EconomicMoney.nonNegative(new BigDecimal("10000000000000000")));
    assertThrows(NullPointerException.class, () -> EconomicMoney.nonNegative(null));
  }
}
