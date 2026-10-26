package ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.GatewayEconomicPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.configuration.IndividualBudgetSettings;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import java.util.List;
import java.time.Instant;
import java.util.Set;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.stereotype.Component;

/** Rechaza activaciones incompletas antes de aceptar tráfico.
 * No inventa políticas comerciales. */
@Component
public final class GatewayEconomicReadiness implements SmartInitializingSingleton {
  /** Único consumidor lógico conectado explícitamente. */
  private static final Set<ModelFunction> CONNECTED = Set.of(ModelFunction.TUTOR);
  /** Una sola autoridad de política por función. */
  private static final int REQUIRED_POLICIES = 1;
  /** Configuración estática. */
  private final GatewayEconomicSettings settings;
  /** Implementaciones explícitas; vacío por defecto. */
  private final List<GatewayEconomicPolicyPort> policies;
  /** Modo por costo, excluyente con resolvers de tarifa fija. */
  private final IndividualBudgetSettings individual;
  /** Infraestructura técnica requerida en activación. */
  private final boolean recovery;
  /** Observación durable requerida incluso en modo OBSERVE. */
  private final boolean observation;

  /** @param settingsParam flags
   * @param policiesParam resolvers registrados */
  public GatewayEconomicReadiness(GatewayEconomicSettings settingsParam, List<GatewayEconomicPolicyPort> policiesParam) {
    this(settingsParam, policiesParam, new IndividualBudgetSettings(
        null,
        null,
        null,
        new IndividualBudgetSettings.Activation(null, null, null),
        null), false, false);
  }

  /** @param settingsParam flags existentes
   * @param policiesParam resolvers fijos
   * @param individualParam política por costo
   * @param recoveryParam recuperación explícita
   * @param observationParam observación durable */
  @Autowired
  public GatewayEconomicReadiness(GatewayEconomicSettings settingsParam, List<GatewayEconomicPolicyPort> policiesParam,
      IndividualBudgetSettings individualParam, @Value("${llm.gateway.economy.recovery-enabled:false}") boolean recoveryParam,
      @Value("${llm.gateway.economy.observation-enabled:false}") boolean observationParam) {
    settings = settingsParam;
    policies = List.copyOf(policiesParam);
    individual = individualParam;
    recovery = recoveryParam;
    observation = observationParam;
  }

  @Override
  public void afterSingletonsInstantiated() {
    if (individual.mode() != IndividualBudgetSettings.Mode.OFF) {
      validateIndividual();
      return;
    }
    if (!settings.charging()) {
      return;
    }
    if (settings.functions().isEmpty() || !CONNECTED.containsAll(settings.functions())) {
      throw new IllegalStateException("charging-enabled requiere enabled-functions con consumidores lógicos conectados");
    }
    for (ModelFunction function : settings.functions()) {
      long supported = policies.stream().filter(policy -> policy.supportedFunctions().contains(function)).count();
      if (supported != REQUIRED_POLICIES) {
        throw new IllegalStateException("charging-enabled requiere exactamente una política preparada para " + function);
      }
    }
  }

  private void validateIndividual() {
    if (!observation) {
      throw new IllegalStateException("El presupuesto individual requiere observation-enabled=true");
    }
    if (individual.mode() == IndividualBudgetSettings.Mode.OBSERVE) {
      if (settings.charging()) {
        throw new IllegalStateException("OBSERVE no permite charging-enabled=true");
      }
      return;
    }
    if (!settings.charging() || !settings.protection() || !settings.functions().equals(CONNECTED)
        || !recovery || !policies.isEmpty()) {
      throw new IllegalStateException("ENFORCE requiere charging, protection, recovery, enabled-functions=TUTOR y ningún resolver FIXED");
    }
    if (individual.activationCutoff().isAfter(Instant.now())) {
      throw new IllegalStateException("El corte prospectivo debe haber comenzado antes de activar ENFORCE");
    }
  }
}
