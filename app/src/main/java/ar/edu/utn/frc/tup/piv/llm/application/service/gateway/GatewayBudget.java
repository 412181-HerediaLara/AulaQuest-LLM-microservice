package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import ar.edu.utn.frc.tup.piv.llm.application.model.AiDailyUsage;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.EnumMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Presupuesto diario por función de IA (EP-02, restricción "presupuesto y
 * cuotas por función y por período"). MOCK: límites hardcodeados y contadores
 * en memoria (se pierden al reiniciar); el paso real es persistirlos y
 * editarlos por admin. Alerta por LOG al 80 % y al agotarse. */
@Component
public class GatewayBudget {
  /** Logger para las alertas de presupuesto (80% y agotado). */
  private static final Logger LOG = LoggerFactory.getLogger(GatewayBudget.class);
  /** Fracción del límite a partir de la cual se emite la alerta temprana por
   * LOG. */
  private static final double ALERT_RATIO = 0.8;
  /** Tope diario de llamadas para la función TUTOR. */
  private static final int TUTOR_MAX_CALLS = 5000;
  /** Tope diario de costo (USD) para la función TUTOR. */
  private static final double TUTOR_MAX_COST_USD = 10.0;
  /** Tope diario de llamadas para la función EVALUATOR. */
  private static final int EVALUATOR_MAX_CALLS = 2000;
  /** Tope diario de costo (USD) para la función EVALUATOR. */
  private static final double EVALUATOR_MAX_COST_USD = 20.0;
  /** Tope diario de llamadas para la función MODERATOR. */
  private static final int MODERATOR_MAX_CALLS = 20000;
  /** Tope diario de costo (USD) para la función MODERATOR. */
  private static final double MODERATOR_MAX_COST_USD = 5.0;
  /** Tope diario de llamadas para la función GENERATOR. */
  private static final int GENERATOR_MAX_CALLS = 500;
  /** Tope diario de costo (USD) para la función GENERATOR. */
  private static final double GENERATOR_MAX_COST_USD = 5.0;
  /** Tope diario de llamadas para la función EMBEDDING. */
  private static final int EMBEDDING_MAX_CALLS = 10000;
  /** Plantilla clonada por función para su contador de llamadas en cero. */
  private static final int[] EMPTY_CALL_COUNTER = new int[1];
  /** Plantilla clonada por función para su contador de costo en cero. */
  private static final double[] EMPTY_COST_COUNTER = new double[1];
  /** Reloj usado para determinar el período (día UTC) vigente; inyectable para
   * tests. */
  private final Clock clock;
  /** Límite configurado por función. */
  private final Map<ModelFunction, Limit> limits = new EnumMap<>(ModelFunction.class);
  /** Llamadas consumidas en el período vigente, por función (arreglo de 1 celda
   * mutable). */
  private final Map<ModelFunction, int[]> calls = new EnumMap<>(ModelFunction.class);
  /** Costo (USD) consumido en el período vigente, por función (arreglo de 1
   * celda mutable). */
  private final Map<ModelFunction, double[]> cost = new EnumMap<>(ModelFunction.class);
  /** Día UTC del período de contadores vigente; se resetea en {@link
   * #rollover()}. */
  private LocalDate period;

  /** Crea el presupuesto con los límites por defecto y el reloj del sistema en
   * UTC. */
  public GatewayBudget() {
    this(Clock.systemUTC());
  }

  GatewayBudget(Clock clockParam) {
    this.clock = clockParam;
    this.period = LocalDate.now(clockParam.withZone(ZoneOffset.UTC));
    limits.put(ModelFunction.TUTOR, new Limit(TUTOR_MAX_CALLS, TUTOR_MAX_COST_USD));
    limits.put(ModelFunction.EVALUATOR, new Limit(EVALUATOR_MAX_CALLS, EVALUATOR_MAX_COST_USD));
    limits.put(ModelFunction.MODERATOR, new Limit(MODERATOR_MAX_CALLS, MODERATOR_MAX_COST_USD));
    limits.put(ModelFunction.GENERATOR, new Limit(GENERATOR_MAX_CALLS, GENERATOR_MAX_COST_USD));
    limits.put(ModelFunction.EMBEDDING, new Limit(EMBEDDING_MAX_CALLS, 2.0));
    for (ModelFunction f : ModelFunction.values()) {
      calls.put(f, EMPTY_CALL_COUNTER.clone());
      cost.put(f, EMPTY_COST_COUNTER.clone());
    }
  }

  /** Límite diario configurado para una función de IA.
   * @param maxCalls cantidad máxima de llamadas permitidas en el período
   * @param maxCostUsd costo máximo (USD) permitido en el período */
  public record Limit(int maxCalls, double maxCostUsd) { }

  /** Estado del presupuesto de una función al momento de la consulta.
   * @param function función de IA consultada
   * @param period período (día UTC) al que corresponden los contadores
   * @param calls llamadas ya consumidas en el período
   * @param costUsd costo (USD) ya consumido en el período
   * @param limit límite configurado para la función */
  public record Snapshot(
      ModelFunction function, LocalDate period, int calls, double costUsd, Limit limit) { }

  /** Sobrescribe el límite diario de una función (uso administrativo/pruebas).
   * @param function función de IA cuyo límite se cambia
   * @param limit nuevo límite a aplicar */
  public synchronized void setLimit(ModelFunction function, Limit limit) {
    limits.put(function, limit);
  }

  /** Falla si la función ya agotó su presupuesto del período.
   * @param function función de IA a verificar antes de invocar al proveedor
   * @throws BudgetExceededException si la función ya alcanzó su tope */
  public synchronized void check(ModelFunction function) {
    rollover();
    Limit limit = limits.get(function);
    if (calls.get(function)[0] >= limit.maxCalls() || cost.get(function)[0] >= limit.maxCostUsd()) {
      LOG.error("ALERTA presupuesto agotado function={} period={}", function, period);
      throw new BudgetExceededException(
          function, "La función " + function.name().toLowerCase(java.util.Locale.ROOT) + " agotó su presupuesto diario");
    }
  }

  /** Registra el consumo de una llamada ya realizada, actualizando contadores y
   * emitiendo la alerta de 80% si corresponde.
   * @param function función de IA que consumió presupuesto
   * @param costUsd costo (USD) de la llamada realizada */
  public synchronized void record(ModelFunction function, double costUsd) {
    rollover();
    calls.get(function)[0]++;
    cost.get(function)[0] += costUsd;
    Limit limit = limits.get(function);
    if (calls.get(function)[0] == (int) Math.ceil(limit.maxCalls() * ALERT_RATIO)
        || cost.get(function)[0] >= limit.maxCostUsd() * ALERT_RATIO) {
      LOG.warn(
          "ALERTA presupuesto al 80% function={} calls={} costUsd={}",
          function, calls.get(function)[0], cost.get(function)[0]);
    }
  }

  /** Reemplaza los contadores del período vigente por lo ya persistido.
   * Las funciones que no aparecen quedan en cero.
   * @param usage consumo acumulado del día por función */
  public synchronized void restore(java.util.Collection<AiDailyUsage> usage) {
    rollover();
    calls.values().forEach(a -> a[0] = 0);
    cost.values().forEach(a -> a[0] = 0);
    for (AiDailyUsage item : usage) {
      calls.get(item.function())[0] = (int) Math.min(item.calls(), Integer.MAX_VALUE);
      cost.get(item.function())[0] = item.costUsd().doubleValue();
    }
  }

  /** @param function función de IA a consultar
   * @return estado actual del presupuesto de la función en el período */
  public synchronized Snapshot snapshot(ModelFunction function) {
    rollover();
    return new Snapshot(
        function, period, calls.get(function)[0], cost.get(function)[0], limits.get(function));
  }

  private void rollover() {
    LocalDate today = LocalDate.now(clock.withZone(ZoneOffset.UTC));
    if (!today.equals(period)) {
      period = today;
      calls.values().forEach(a -> a[0] = 0);
      cost.values().forEach(a -> a[0] = 0);
    }
  }
}
