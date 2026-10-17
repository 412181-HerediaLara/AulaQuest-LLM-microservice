package ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Habilitación técnica sin tarifas ni políticas implícitas. */
@Component
public final class GatewayEconomicSettings {
  /** Cobro global opt-in. */
  private final boolean chargingActive;
  /** Funciones expresamente seleccionadas; por defecto ninguna. */
  private final Set<ModelFunction> functions;

  /** @param observation observación física requerida
   * @param chargingParam activación global
   * @param enabledFunctions lista cerrada de funciones opt-in */
  public GatewayEconomicSettings(
      @Value("${llm.gateway.economy.observation-enabled:false}") boolean observation,
      @Value("${llm.gateway.economy.charging-enabled:false}") boolean chargingParam,
      @Value("${llm.gateway.economy.enabled-functions:}") String enabledFunctions) {
    if (chargingParam && !observation) {
      throw new IllegalArgumentException("Cobrar requiere observación durable");
    }
    chargingActive = chargingParam;
    functions = Arrays.stream(enabledFunctions.split(",")).map(String::trim).filter(value -> !value.isEmpty())
        .map(ModelFunction::valueOf).collect(Collectors.toUnmodifiableSet());
  }

  /** @param function función consultada
   * @return habilitación conjunta, nunca aprobación de negocio */
  public boolean enabled(ModelFunction function) {
    return chargingActive && functions.contains(function);
  }

  /** @return protección administrativa opt-in del ledger */
  public boolean charging() {
    return chargingActive;
  }
}
