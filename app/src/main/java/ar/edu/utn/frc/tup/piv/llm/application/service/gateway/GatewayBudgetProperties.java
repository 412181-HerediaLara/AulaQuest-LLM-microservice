package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.math.BigDecimal;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** Límites diarios por función que pisan los de {@link GatewayBudget}
 * (`llm.gateway.budget.limits.<función>.max-calls` y `.max-cost-usd`). La
 * función se escribe con guiones o guiones bajos, sin distinguir mayúsculas
 * (ej. `social-moderation`). Una función ausente conserva su límite por
 * defecto; una desconocida o con un límite no positivo impide arrancar. */
@Component
@ConfigurationProperties(prefix = "llm.gateway.budget")
public class GatewayBudgetProperties {
  /** Límites declarados, por nombre de función. */
  private Map<String, Limit> limits;

  /** Sin límites declarados: rigen los de por defecto. */
  public GatewayBudgetProperties() {
    this.limits = new HashMap<>();
  }

  /** @return límites declarados, por nombre de función */
  public Map<String, Limit> getLimits() {
    return limits;
  }

  /** @param limitsParam límites declarados, por nombre de función */
  public void setLimits(Map<String, Limit> limitsParam) {
    this.limits = limitsParam == null ? new HashMap<>() : limitsParam;
  }

  /** @return los límites declarados, ya asociados a su función
   * @throws IllegalArgumentException si una función no existe o un límite no
   *     es positivo */
  public Map<ModelFunction, GatewayBudget.Limit> overrides() {
    Map<ModelFunction, GatewayBudget.Limit> result = new EnumMap<>(ModelFunction.class);
    limits.forEach((name, limit) -> result.put(functionOf(name), limit.toBudgetLimit(name)));
    return result;
  }

  private static ModelFunction functionOf(String name) {
    String normalized = name.strip().replace('-', '_').toUpperCase(Locale.ROOT);
    try {
      return ModelFunction.valueOf(normalized);
    } catch (IllegalArgumentException unknown) {
      throw new IllegalArgumentException(
          "llm.gateway.budget.limits: función desconocida '" + name + "'", unknown);
    }
  }

  /** Límite diario de una función, enlazable desde la configuración. */
  public static class Limit {
    /** Llamadas máximas por día. */
    private int maxCalls;
    /** Costo máximo por día, en USD. */
    private BigDecimal maxCostUsd = BigDecimal.ZERO;

    /** Sin valores: no es válido hasta que se declaren. */
    public Limit() {
      this.maxCalls = 0;
    }

    /** @return llamadas máximas por día */
    public int getMaxCalls() {
      return maxCalls;
    }

    /** @param maxCallsParam llamadas máximas por día */
    public void setMaxCalls(int maxCallsParam) {
      this.maxCalls = maxCallsParam;
    }

    /** @return costo máximo por día, en USD */
    public BigDecimal getMaxCostUsd() {
      return maxCostUsd;
    }

    /** @param maxCostUsdParam costo máximo por día, en USD */
    public void setMaxCostUsd(BigDecimal maxCostUsdParam) {
      this.maxCostUsd = maxCostUsdParam;
    }

    private GatewayBudget.Limit toBudgetLimit(String name) {
      if (maxCalls <= 0 || maxCostUsd == null || maxCostUsd.signum() <= 0) {
        throw new IllegalArgumentException(
            "llm.gateway.budget.limits." + name + ": max-calls y max-cost-usd deben ser positivos");
      }
      return new GatewayBudget.Limit(maxCalls, maxCostUsd);
    }
  }
}
