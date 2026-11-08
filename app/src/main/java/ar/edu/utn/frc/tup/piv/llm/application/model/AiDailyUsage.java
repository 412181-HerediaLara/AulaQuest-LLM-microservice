package ar.edu.utn.frc.tup.piv.llm.application.model;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.math.BigDecimal;

/** Consumo acumulado de una funcion en un periodo, para reconstruir los
 * contadores al arrancar.
 * @param function funcion de IA
 * @param calls llamadas exitosas del periodo
 * @param costUsd costo exacto acumulado del periodo
 * @param tokens tokens acumulados del periodo */
public record AiDailyUsage(
    ModelFunction function, long calls, BigDecimal costUsd, long tokens) {

  /** Constructor para consumidores sin detalle de tokens.
   * @param functionParam función de IA
   * @param callsParam llamadas acumuladas
   * @param costUsdParam costo acumulado */
  public AiDailyUsage(ModelFunction functionParam, long callsParam, BigDecimal costUsdParam) {
    this(functionParam, callsParam, costUsdParam, 0);
  }
}
