package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import ar.edu.utn.frc.tup.piv.llm.application.model.AiDailyUsage;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GatewayBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.EnumMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Presupuesto operativo diario por función. Los contadores se reconstruyen
 * del registro de uso al arrancar. Tutor consulta su política vigente al
 * admitir una llamada y conserva los valores base si aún no hay una versión. */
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
  private static final BigDecimal TUTOR_MAX_COST_USD = BigDecimal.valueOf(10);
  /** Tope diario de llamadas para la función EVALUATOR. */
  private static final int EVALUATOR_MAX_CALLS = 2000;
  /** Tope diario de costo (USD) para la función EVALUATOR. */
  private static final BigDecimal EVALUATOR_MAX_COST_USD = BigDecimal.valueOf(20);
  /** Tope diario de llamadas para la función MODERATOR. */
  private static final int MODERATOR_MAX_CALLS = 20000;
  /** Tope diario de costo (USD) para la función MODERATOR. */
  private static final BigDecimal MODERATOR_MAX_COST_USD = BigDecimal.valueOf(5);
  /** Tope diario de llamadas para la función GENERATOR. */
  private static final int GENERATOR_MAX_CALLS = 500;
  /** Tope diario de costo (USD) para la función GENERATOR. */
  private static final BigDecimal GENERATOR_MAX_COST_USD = BigDecimal.valueOf(5);
  /** Daily call cap for the authoring copilot. */
  private static final int AUTHORING_MAX_CALLS = 500;
  /** Daily cost cap (USD) for the authoring copilot. */
  private static final BigDecimal AUTHORING_MAX_COST_USD = BigDecimal.valueOf(5);
  /** Tope diario de llamadas para la función EMBEDDING. */
  private static final int EMBEDDING_MAX_CALLS = 10000;
  /** Tope diario de llamadas de la moderación social en vivo y en cola. Es
   * alto a propósito: al agotarse, ningún mensaje se modera hasta el día
   * siguiente. Se ajusta con llm.gateway.budget.limits.*/
  private static final int SOCIAL_MODERATION_MAX_CALLS = 100_000;
  /** Tope diario de costo (USD) de la moderación social en vivo y en cola. */
  private static final BigDecimal SOCIAL_MODERATION_MAX_COST_USD = BigDecimal.valueOf(100);
  /** Tope diario de llamadas de la moderación social en lote. */
  private static final int SOCIAL_MODERATION_BATCH_MAX_CALLS = 5000;
  /** Tope diario de costo (USD) de la moderación social en lote. */
  private static final BigDecimal SOCIAL_MODERATION_BATCH_MAX_COST_USD = BigDecimal.valueOf(5);
  /** Tope diario de llamadas del corrector de preguntas abiertas: los dos
   * embeddings y el juez de cada corrección. Al agotarse, el corrector cae al
   * resultado sin IA. Se ajusta con llm.gateway.budget.limits.*/
  private static final int OPEN_ANSWER_GRADER_MAX_CALLS = 6000;
  /** Tope diario de costo (USD) del corrector de preguntas abiertas. */
  private static final BigDecimal OPEN_ANSWER_GRADER_MAX_COST_USD = BigDecimal.valueOf(5);
  /** Tope diario de llamadas del evaluador de desafíos prácticos. */
  private static final int PRACTICAL_GRADER_MAX_CALLS = 2000;
  /** Tope diario de costo (USD) del evaluador de desafíos prácticos. */
  private static final BigDecimal PRACTICAL_GRADER_MAX_COST_USD = BigDecimal.valueOf(20);
  /** Tope diario de llamadas del agente cuando usa su función propia. */
  private static final int AGENT_MAX_CALLS = 2000;
  /** Tope diario de costo (USD) del agente cuando usa su función propia. */
  private static final BigDecimal AGENT_MAX_COST_USD = BigDecimal.valueOf(5);
  /** Plantilla clonada por función para su contador de llamadas en cero. */
  private static final int[] EMPTY_CALL_COUNTER = new int[1];
  /** Fracción del tope de costo a partir de la cual se alerta. */
  private static final BigDecimal COST_ALERT_RATIO = new BigDecimal("0.8");
  /** Reloj usado para determinar el período (día UTC) vigente; inyectable para
   * tests. */
  private final Clock clock;
  /** Fuente de la política administrativa del tutor. */
  private final GatewayBudgetPort policies;
  /** Solicitudes del tutor admitidas que aún no terminaron en esta instancia. */
  private int tutorInFlight;
  /** Tokens del tutor consumidos en el día UTC vigente. */
  private long tutorTokens;
  /** Límite configurado por función. */
  private final Map<ModelFunction, Limit> limits = new EnumMap<>(ModelFunction.class);
  /** Llamadas consumidas en el período vigente, por función (arreglo de 1 celda
   * mutable). */
  private final Map<ModelFunction, int[]> calls = new EnumMap<>(ModelFunction.class);
  /** Costo (USD) consumido en el período vigente, por función (arreglo de 1
   * celda mutable). */
  private final Map<ModelFunction, BigDecimal> cost = new EnumMap<>(ModelFunction.class);
  /** Día UTC del período de contadores vigente; se resetea en {@link
   * #rollover()}. */
  private LocalDate period;

  /** Crea el presupuesto con los límites por defecto y el reloj del sistema en
   * UTC. */
  public GatewayBudget() {
    this(Clock.systemUTC());
  }

  /** @param properties límites configurados que pisan los de por defecto */
  public GatewayBudget(GatewayBudgetProperties properties) {
    this(properties, null);
  }

  /** @param properties límites configurados
   * @param policiesParam repositorio de políticas activas */
  @Autowired
  public GatewayBudget(GatewayBudgetProperties properties, GatewayBudgetPort policiesParam) {
    this(Clock.systemUTC(), policiesParam);
    properties.overrides().forEach(limits::put);
  }

  GatewayBudget(Clock clockParam) {
    this(clockParam, null);
  }

  GatewayBudget(Clock clockParam, GatewayBudgetPort policiesParam) {
    this.clock = clockParam;
    this.policies = policiesParam;
    this.period = LocalDate.now(clockParam.withZone(ZoneOffset.UTC));
    limits.put(ModelFunction.TUTOR, new Limit(TUTOR_MAX_CALLS, TUTOR_MAX_COST_USD));
    limits.put(ModelFunction.EVALUATOR, new Limit(EVALUATOR_MAX_CALLS, EVALUATOR_MAX_COST_USD));
    limits.put(ModelFunction.MODERATOR, new Limit(MODERATOR_MAX_CALLS, MODERATOR_MAX_COST_USD));
    limits.put(ModelFunction.GENERATOR, new Limit(GENERATOR_MAX_CALLS, GENERATOR_MAX_COST_USD));
    limits.put(ModelFunction.AUTHORING, new Limit(AUTHORING_MAX_CALLS, AUTHORING_MAX_COST_USD));
    limits.put(ModelFunction.EMBEDDING, new Limit(EMBEDDING_MAX_CALLS, BigDecimal.valueOf(2)));
    limits.put(
        ModelFunction.SOCIAL_MODERATION,
        new Limit(SOCIAL_MODERATION_MAX_CALLS, SOCIAL_MODERATION_MAX_COST_USD));
    limits.put(
        ModelFunction.SOCIAL_MODERATION_QUEUE,
        new Limit(SOCIAL_MODERATION_MAX_CALLS, SOCIAL_MODERATION_MAX_COST_USD));
    limits.put(
        ModelFunction.SOCIAL_MODERATION_BATCH,
        new Limit(SOCIAL_MODERATION_BATCH_MAX_CALLS, SOCIAL_MODERATION_BATCH_MAX_COST_USD));
    limits.put(
        ModelFunction.OPEN_ANSWER_GRADER,
        new Limit(OPEN_ANSWER_GRADER_MAX_CALLS, OPEN_ANSWER_GRADER_MAX_COST_USD));
    limits.put(
        ModelFunction.PRACTICAL_GRADER,
        new Limit(PRACTICAL_GRADER_MAX_CALLS, PRACTICAL_GRADER_MAX_COST_USD));
    limits.put(ModelFunction.AGENT, new Limit(AGENT_MAX_CALLS, AGENT_MAX_COST_USD));
    for (ModelFunction f : ModelFunction.values()) {
      calls.put(f, EMPTY_CALL_COUNTER.clone());
      cost.put(f, BigDecimal.ZERO);
    }
  }

  /** Límite diario configurado para una función de IA.
   * @param maxCalls cantidad máxima de llamadas permitidas en el período
   * @param maxCostUsd costo máximo (USD) permitido en el período */
  public record Limit(int maxCalls, BigDecimal maxCostUsd) { }

  /** Estado del presupuesto de una función al momento de la consulta.
   * @param function función de IA consultada
   * @param period período (día UTC) al que corresponden los contadores
   * @param calls llamadas ya consumidas en el período
   * @param costUsd costo (USD) ya consumido en el período
   * @param limit límite configurado para la función */
  public record Snapshot(
      ModelFunction function, LocalDate period, int calls, BigDecimal costUsd, Limit limit) { }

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
    // Los topes protegen la plata de la plataforma: la key personal y los
    // proveedores en proceso no cuentan.
    if (PersonalKeyCall.active() || LocalProviderCall.active()) {
      return;
    }
    var policy = tutorPolicy(function);
    check(function, policy);
  }

  /** Reserva un lugar para la llamada del tutor.
   * @param function función de la llamada
   * @return permiso que se cierra al terminar la ejecución */
  synchronized Permit admit(ModelFunction function) {
    if (PersonalKeyCall.active() || LocalProviderCall.active()) {
      return Permit.NOOP;
    }
    check(function, tutorPolicy(function));
    if (function != ModelFunction.TUTOR) {
      return Permit.NOOP;
    }
    tutorInFlight++;
    return this::releaseTutor;
  }

  private synchronized void releaseTutor() {
    tutorInFlight--;
  }

  private void check(ModelFunction function, GatewayBudgetPort.BudgetPolicyLimits policy) {
    rollover();
    Limit limit = effectiveLimit(function, policy);
    long inFlight = function == ModelFunction.TUTOR ? tutorInFlight : 0;
    boolean tokensExhausted = policy != null && tutorTokens >= policy.maxTokens();
    if (calls.get(function)[0] + inFlight >= limit.maxCalls() || tokensExhausted
        || cost.get(function).compareTo(limit.maxCostUsd()) >= 0) {
      LOG.error("ALERTA presupuesto agotado function={} period={}", function, period);
      throw new BudgetExceededException(
          function, "La función " + function.name().toLowerCase(java.util.Locale.ROOT) + " agotó su presupuesto diario");
    }
  }

  private GatewayBudgetPort.BudgetPolicyLimits tutorPolicy(ModelFunction function) {
    return function == ModelFunction.TUTOR && policies != null
        ? policies.currentLimits(function).orElse(null)
        : null;
  }

  private Limit effectiveLimit(ModelFunction function, GatewayBudgetPort.BudgetPolicyLimits policy) {
    return policy == null ? limits.get(function)
        : new Limit((int) Math.min(Integer.MAX_VALUE, policy.maxCalls()), policy.maxCostUsd());
  }

  /** Permiso que se libera aun si el proveedor o el breaker rechazan la llamada. */
  @FunctionalInterface
  interface Permit extends AutoCloseable {
    /** Permiso sin reserva de concurrencia. */
    Permit NOOP = () -> { };

    @Override
    void close();
  }

  /** Registra el consumo de una llamada ya realizada, actualizando contadores y
   * emitiendo la alerta de 80% si corresponde.
   * @param function función de IA que consumió presupuesto
   * @param costUsd costo (USD) de la llamada realizada */
  public void record(ModelFunction function, BigDecimal costUsd) {
    record(function, costUsd, 0);
  }

  /** Registra la llamada y los tokens informados por el proveedor.
   * @param function función que consumió presupuesto
   * @param costUsd costo de la llamada
   * @param tokens tokens de entrada y salida */
  synchronized void record(ModelFunction function, BigDecimal costUsd, long tokens) {
    if (PersonalKeyCall.active() || LocalProviderCall.active()) {
      return;
    }
    rollover();
    calls.get(function)[0]++;
    if (function == ModelFunction.TUTOR) {
      tutorTokens += tokens;
    }
    cost.merge(function, costUsd, BigDecimal::add);
    Limit limit = limits.get(function);
    if (calls.get(function)[0] == (int) Math.ceil(limit.maxCalls() * ALERT_RATIO)
        || cost.get(function).compareTo(limit.maxCostUsd().multiply(COST_ALERT_RATIO)) >= 0) {
      LOG.warn(
          "ALERTA presupuesto al 80% function={} calls={} costUsd={}",
          function, calls.get(function)[0], cost.get(function));
    }
  }

  /** Reemplaza los contadores del período vigente por lo ya persistido.
   * Las funciones que no aparecen quedan en cero.
   * @param usage consumo acumulado del día por función */
  public synchronized void restore(java.util.Collection<AiDailyUsage> usage) {
    rollover();
    calls.values().forEach(a -> a[0] = 0);
    cost.replaceAll((f, c) -> BigDecimal.ZERO);
    tutorTokens = 0;
    for (AiDailyUsage item : usage) {
      if (item.function() == ModelFunction.TUTOR) {
        tutorTokens = item.tokens();
      }
      calls.get(item.function())[0] = (int) Math.min(item.calls(), Integer.MAX_VALUE);
      cost.put(item.function(), item.costUsd());
    }
  }

  /** @param function función de IA a consultar
   * @return estado actual del presupuesto de la función en el período */
  public synchronized Snapshot snapshot(ModelFunction function) {
    rollover();
    return new Snapshot(
        function, period, calls.get(function)[0], cost.get(function), effectiveLimit(function, tutorPolicy(function)));
  }

  private void rollover() {
    LocalDate today = LocalDate.now(clock.withZone(ZoneOffset.UTC));
    if (!today.equals(period)) {
      period = today;
      tutorTokens = 0;
      calls.values().forEach(a -> a[0] = 0);
      cost.replaceAll((f, c) -> BigDecimal.ZERO);
    }
  }
}
