package ar.edu.utn.frc.tup.piv.llm.application.model;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.math.BigDecimal;
import java.util.UUID;

/** Consumo acumulado para reconstruir contadores al arrancar.
 * @param function funcion de IA
 * @param calls llamadas exitosas del periodo
 * @param costUsd costo exacto acumulado del periodo
 * @param tokens tokens de entrada y salida registrados
 * @param organizationId organizacion de las llamadas, o {@code null} si no tienen */
public record AiDailyUsage(
    ModelFunction function, long calls, BigDecimal costUsd, long tokens, UUID organizationId) {
  /** Sin organizacion.
   * @param functionParam funcion de IA
   * @param callsParam llamadas exitosas del periodo
   * @param costUsdParam costo exacto acumulado del periodo */
  public AiDailyUsage(ModelFunction functionParam, long callsParam, BigDecimal costUsdParam) {
    this(functionParam, callsParam, costUsdParam, 0, null);
  }

  /** @param functionParam función de IA
   * @param callsParam llamadas registradas
   * @param costUsdParam costo registrado
   * @param organizationParam organización del consumo */
  public AiDailyUsage(ModelFunction functionParam, long callsParam, BigDecimal costUsdParam,
      UUID organizationParam) {
    this(functionParam, callsParam, costUsdParam, 0, organizationParam);
  }

  /** @param functionParam función de IA
   * @param callsParam llamadas registradas
   * @param costUsdParam costo registrado
   * @param tokensParam tokens registrados */
  public AiDailyUsage(ModelFunction functionParam, long callsParam, BigDecimal costUsdParam,
      long tokensParam) {
    this(functionParam, callsParam, costUsdParam, tokensParam, null);
  }
}
