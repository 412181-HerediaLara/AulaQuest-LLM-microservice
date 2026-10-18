package ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.GatewayEconomicPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.List;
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

  /** @param settingsParam flags
   * @param policiesParam resolvers registrados */
  public GatewayEconomicReadiness(GatewayEconomicSettings settingsParam, List<GatewayEconomicPolicyPort> policiesParam) {
    settings = settingsParam;
    policies = List.copyOf(policiesParam);
  }

  @Override
  public void afterSingletonsInstantiated() {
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
}
