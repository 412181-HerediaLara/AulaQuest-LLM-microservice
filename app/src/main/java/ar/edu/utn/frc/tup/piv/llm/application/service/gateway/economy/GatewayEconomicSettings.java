package ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Habilitación técnica sin tarifas ni políticas implícitas. */
@Component
public final class GatewayEconomicSettings {
  /** Cobro global opt-in. */
  private final boolean chargingActive;
  /** Protege compromisos incluso con nuevas admisiones apagadas. */
  private final boolean balanceProtection;
  /** Funciones expresamente seleccionadas; por defecto ninguna. */
  private final Set<ModelFunction> selectedFunctions;

  /** @param observation observación física requerida
   * @param chargingParam activación global
   * @param enabledFunctions lista cerrada de funciones opt-in
   * @deprecated compatibilidad de fixtures; usar cuatro argumentos con protección explícita */
  @Deprecated
  public GatewayEconomicSettings(
      boolean observation, boolean chargingParam, String enabledFunctions) {
    this(observation, chargingParam, enabledFunctions, chargingParam);
  }

  /** @param observation observación requerida para cobrar
   * @param chargingParam nuevas admisiones
   * @param enabledFunctions funciones seleccionadas
   * @param protectionParam protección independiente de compromisos */
  @Autowired
  public GatewayEconomicSettings(
      @Value("${llm.gateway.economy.observation-enabled:false}") boolean observation,
      @Value("${llm.gateway.economy.charging-enabled:false}") boolean chargingParam,
      @Value("${llm.gateway.economy.enabled-functions:}") String enabledFunctions,
      @Value("${llm.gateway.economy.balance-protection-enabled:false}") boolean protectionParam) {
    if (chargingParam && !observation) {
      throw new IllegalArgumentException("Cobrar requiere observación durable");
    }
    if (chargingParam && !protectionParam) {
      throw new IllegalArgumentException("charging-enabled requiere balance-protection-enabled=true");
    }
    chargingActive = chargingParam;
    balanceProtection = protectionParam;
    selectedFunctions = Arrays.stream(enabledFunctions.split(",")).map(String::trim).filter(value -> !value.isEmpty())
        .map(GatewayEconomicSettings::function).collect(Collectors.toUnmodifiableSet());
  }

  /** @param function función consultada
   * @return habilitación conjunta, nunca aprobación de negocio */
  public boolean enabled(ModelFunction function) {
    return chargingActive && selectedFunctions.contains(function);
  }

  /** @return admisión global de nuevos cargos, independiente de la protección */
  public boolean charging() {
    return chargingActive;
  }

  /** @return protección opt-in de compromisos ya existentes */
  public boolean protection() {
    return balanceProtection;
  }

  /** @return selección inmutable de funciones */
  public Set<ModelFunction> functions() {
    return selectedFunctions;
  }

  private static ModelFunction function(String value) {
    try {
      return ModelFunction.valueOf(value);
    } catch (IllegalArgumentException invalid) {
      throw new IllegalArgumentException("llm.gateway.economy.enabled-functions contiene una función no admitida", invalid);
    }
  }
}
