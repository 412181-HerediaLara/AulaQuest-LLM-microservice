package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import ar.edu.utn.frc.tup.piv.llm.application.model.AiDailyUsage;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GatewayBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Presupuesto diario por función de IA (EP-02, restricción "presupuesto y
 * cuotas por función y por período"), por organización (M7): agotar el de una
 * no frena a otra. MOCK: límites hardcodeados y contadores
 * en memoria (se pierden al reiniciar); el paso real es persistirlos y
 * editarlos por admin. Alerta por LOG al 80 % y al agotarse. */
@Component
public class GatewayBudget {
  /** Logger para las alertas de presupuesto (80% y agotado). */
  private static final Logger LOG = LoggerFactory.getLogger(GatewayBudget.class);
  /** Fracción del límite a partir de la cual se emite la alerta temprana por
   * LOG. */
  private static final double ALERT_RATIO = 0.8;
  /** Tope diario de llamadas de CODE_AGENT (presupuesto propio, igual al del Tutor). */
  private static final int CODE_AGENT_MAX_CALLS = 5000;
  /** Tope diario de costo (USD) para la función CODE_AGENT. */
  private static final BigDecimal CODE_AGENT_MAX_COST_USD = BigDecimal.valueOf(10);
  /** Tope diario de llamadas para la función TUTOR. */
  private static final int TUTOR_MAX_CALLS = 5000;
  /** Tope diario de costo (USD) para la función TUTOR. */
  private static final BigDecimal TUTOR_MAX_COST_USD = BigDecimal.valueOf(10);
  /** Tope diario de llamadas para la función EVALUATOR (evaluador A). Cada
   * intento hace de 2 a 5 llamadas; se ajusta con
   * llm.gateway.budget.limits.evaluator.max-calls. */
  private static final int EVALUATOR_MAX_CALLS = 7500;
  /** Tope diario de costo (USD) para la función EVALUATOR. */
  private static final BigDecimal EVALUATOR_MAX_COST_USD = BigDecimal.valueOf(40);
  /** Tope diario de llamadas del evaluador B del equipo: una por intento. */
  private static final int EVALUATOR_B_MAX_CALLS = 3000;
  /** Tope diario de costo (USD) del evaluador B del equipo. */
  private static final BigDecimal EVALUATOR_B_MAX_COST_USD = BigDecimal.valueOf(25);
  /** Tope diario de llamadas del árbitro del equipo: solo los intentos donde A
   * y B difieren de nivel. */
  private static final int EVALUATOR_ARBITER_MAX_CALLS = 1500;
  /** Tope diario de costo (USD) del árbitro del equipo. */
  private static final BigDecimal EVALUATOR_ARBITER_MAX_COST_USD = BigDecimal.valueOf(5);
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
  /** Daily call cap for the calibration copilot (provisional, per K0 usage). */
  private static final int CALIBRATION_COPILOT_MAX_CALLS = 500;
  /** Evaluador B: una llamada por intento, igual que el A; mismo tope. */
  private static final int EVALUATOR_B_MAX_CALLS = 2000;
  /** Costo diario de B (USD); configurable por límites del gateway. */
  private static final BigDecimal EVALUATOR_B_MAX_COST_USD = BigDecimal.valueOf(20);
  /** Árbitro: solo corre ante desacuerdo de nivel, una fracción de los intentos. */
  private static final int EVALUATOR_ARBITER_MAX_CALLS = 1000;
  /** Costo diario del árbitro (USD); configurable por límites del gateway. */
  private static final BigDecimal EVALUATOR_ARBITER_MAX_COST_USD = BigDecimal.valueOf(5);
  /** Daily cost cap (USD) for the calibration copilot (provisional). */
  private static final BigDecimal CALIBRATION_COPILOT_MAX_COST_USD = BigDecimal.valueOf(5);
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
  /** Fracción del tope de costo a partir de la cual se alerta. */
  private static final BigDecimal COST_ALERT_RATIO = new BigDecimal("0.8");
  /** Reloj usado para determinar el período (día UTC) vigente; inyectable para
   * tests. */
  private final Clock clock;
  /** Organización de la llamada: cada una tiene sus propios contadores (M7). */
  private final OrganizationScopeContext organizations;
  /** Política vigente de la organización, opcional en fixtures. */
  private final GatewayBudgetPort policies;
  /** Tokens y permisos del tutor separados por organización y período. */
  private final TutorBudgetState tutor = new TutorBudgetState();
  /** Límite configurado por función, el mismo para cada organización. */
  private final Map<ModelFunction, Limit> limits = new EnumMap<>(ModelFunction.class);
  /** Llamadas consumidas en el período vigente, por organización y función. */
  private final Map<BudgetKey, Integer> calls = new HashMap<>();
  /** Costo (USD) consumido en el período vigente, por organización y función. */
  private final Map<BudgetKey, BigDecimal> cost = new HashMap<>();
  /** Día UTC del período de contadores vigente; se resetea en {@link
   * #rollover()}. */
  private LocalDate period;

  /** Crea el presupuesto con los límites por defecto y el reloj del sistema en
   * UTC, sin organización: todo cuenta en un mismo contador (fixtures). */
  public GatewayBudget() {
    this(Clock.systemUTC());
  }

  /** @param properties límites configurados que pisan los de por defecto
   * @param organizationsParam organización de la llamada */
  public GatewayBudget(GatewayBudgetProperties properties, OrganizationScopeContext organizationsParam) {
    this(properties, organizationsParam, null);
  }

  /** @param properties límites base
   * @param organizationsParam organización de la llamada
   * @param policiesParam política administrativa vigente */
  @Autowired
  public GatewayBudget(GatewayBudgetProperties properties, OrganizationScopeContext organizationsParam,
      GatewayBudgetPort policiesParam) {
    this(Clock.systemUTC(), organizationsParam, policiesParam);
    properties.overrides().forEach(limits::put);
  }

  /** @param properties límites base para fixtures sin contexto explícito */
  public GatewayBudget(GatewayBudgetProperties properties) {
    this(properties, new OrganizationScopeContext(), null);
  }

  GatewayBudget(Clock clockParam) {
    this(clockParam, new OrganizationScopeContext());
  }

  GatewayBudget(Clock clockParam, OrganizationScopeContext organizationsParam) {
    this(clockParam, organizationsParam, null);
  }

  GatewayBudget(Clock clockParam, GatewayBudgetPort policiesParam) {
    this(clockParam, new OrganizationScopeContext(), policiesParam);
  }

  GatewayBudget(Clock clockParam, OrganizationScopeContext organizationsParam, GatewayBudgetPort policiesParam) {
    this.clock = clockParam;
    this.organizations = organizationsParam;
    this.policies = policiesParam;
    this.period = LocalDate.now(clockParam.withZone(ZoneOffset.UTC));
    limits.put(ModelFunction.TUTOR, new Limit(TUTOR_MAX_CALLS, TUTOR_MAX_COST_USD));
    limits.put(ModelFunction.CODE_AGENT, new Limit(CODE_AGENT_MAX_CALLS, CODE_AGENT_MAX_COST_USD));
    limits.put(ModelFunction.EVALUATOR, new Limit(EVALUATOR_MAX_CALLS, EVALUATOR_MAX_COST_USD));
    limits.put(ModelFunction.EVALUATOR_B, new Limit(EVALUATOR_B_MAX_CALLS, EVALUATOR_B_MAX_COST_USD));
    limits.put(ModelFunction.EVALUATOR_ARBITER,
        new Limit(EVALUATOR_ARBITER_MAX_CALLS, EVALUATOR_ARBITER_MAX_COST_USD));
    limits.put(ModelFunction.MODERATOR, new Limit(MODERATOR_MAX_CALLS, MODERATOR_MAX_COST_USD));
    limits.put(ModelFunction.GENERATOR, new Limit(GENERATOR_MAX_CALLS, GENERATOR_MAX_COST_USD));
    limits.put(ModelFunction.AUTHORING, new Limit(AUTHORING_MAX_CALLS, AUTHORING_MAX_COST_USD));
    limits.put(ModelFunction.EVALUATOR_B, new Limit(EVALUATOR_B_MAX_CALLS, EVALUATOR_B_MAX_COST_USD));
    limits.put(ModelFunction.EVALUATOR_ARBITER,
        new Limit(EVALUATOR_ARBITER_MAX_CALLS, EVALUATOR_ARBITER_MAX_COST_USD));
    limits.put(ModelFunction.CALIBRATION_COPILOT,
        new Limit(CALIBRATION_COPILOT_MAX_CALLS, CALIBRATION_COPILOT_MAX_COST_USD));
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

  /** Contador de una función en una organización; {@code null} sin organización.
   * @param organizationId organización de la llamada
   * @param function función de IA */
  private record BudgetKey(UUID organizationId, ModelFunction function) { }

  /** Sobrescribe el límite diario de una función (uso administrativo/pruebas).
   * @param function función de IA cuyo límite se cambia
   * @param limit nuevo límite a aplicar */
  public synchronized void setLimit(ModelFunction function, Limit limit) {
    limits.put(function, limit);
  }

  /** Falla si la función ya agotó el presupuesto del período de la
   * organización de la llamada.
   * @param function función de IA a verificar antes de invocar al proveedor
   * @throws BudgetExceededException si la función ya alcanzó su tope */
  public synchronized void check(ModelFunction function) {
    // Los topes protegen la plata de cada organización: la key personal y los
    // proveedores en proceso no cuentan.
    if (PersonalKeyCall.active() || LocalProviderCall.active()) {
      return;
    }
    rollover();
    BudgetKey key = key(function);
    var policy = tutorPolicy(function);
    Limit limit = effectiveLimit(function, policy);
    if ((long) calls.getOrDefault(key, 0) + tutor.inFlight(function, key.organizationId()) >= limit.maxCalls()
        || tutor.tokensExhausted(function, key.organizationId(), policy)
        || cost.getOrDefault(key, BigDecimal.ZERO).compareTo(limit.maxCostUsd()) >= 0) {
      LOG.error("ALERTA presupuesto agotado function={} organization={} period={}",
          function, key.organizationId(), period);
      throw new BudgetExceededException(
          function, "La función " + function.name().toLowerCase(java.util.Locale.ROOT) + " agotó su presupuesto diario");
    }
  }

  /** @param function función que solicita admisión
   * @return permiso que debe cerrarse al finalizar */
  synchronized Permit admit(ModelFunction function) {
    check(function);
    if (PersonalKeyCall.active() || LocalProviderCall.active() || !function.tutorProfile()) {
      return Permit.NOOP;
    }
    return tutor.acquire(function, key(function).organizationId());
  }

  private GatewayBudgetPort.BudgetPolicyLimits tutorPolicy(ModelFunction function) {
    return function.tutorProfile() && policies != null
        ? policies.currentLimits(function).orElse(null) : null;
  }

  private Limit effectiveLimit(ModelFunction function, GatewayBudgetPort.BudgetPolicyLimits policy) {
    return policy == null ? limits.get(function)
        : new Limit((int) Math.min(Integer.MAX_VALUE, policy.maxCalls()), policy.maxCostUsd());
  }

  /** Permiso que se libera aun ante un rechazo del proveedor o del circuito. */
  @FunctionalInterface
  interface Permit extends AutoCloseable {
    /** Sin reserva para funciones distintas del perfil TUTOR o llamadas exentas. */
    Permit NOOP = () -> { };

    @Override
    void close();
  }

  /** Registra el consumo de una llamada ya realizada en la organización de la
   * llamada, emitiendo la alerta de 80% si corresponde.
   * @param function función de IA que consumió presupuesto
   * @param costUsd costo (USD) de la llamada realizada */
  public void record(ModelFunction function, BigDecimal costUsd) {
    record(function, costUsd, 0);
  }

  /** @param function función consumida
   * @param costUsd costo registrado
   * @param tokens tokens registrados por el proveedor */
  synchronized void record(ModelFunction function, BigDecimal costUsd, long tokens) {
    if (PersonalKeyCall.active() || LocalProviderCall.active()) {
      return;
    }
    rollover();
    BudgetKey key = key(function);
    int used = calls.merge(key, 1, Integer::sum);
    BigDecimal spent = cost.merge(key, costUsd, BigDecimal::add);
    tutor.record(function, key.organizationId(), tokens);
    Limit limit = limits.get(function);
    if (used == (int) Math.ceil(limit.maxCalls() * ALERT_RATIO)
        || spent.compareTo(limit.maxCostUsd().multiply(COST_ALERT_RATIO)) >= 0) {
      LOG.warn(
          "ALERTA presupuesto al 80% function={} organization={} calls={} costUsd={}",
          function, key.organizationId(), used, spent);
    }
  }

  /** Reemplaza los contadores del período vigente por lo ya persistido.
   * Lo que no aparece queda en cero.
   * @param usage consumo acumulado del día por organización y función */
  public synchronized void restore(java.util.Collection<AiDailyUsage> usage) {
    rollover();
    calls.clear();
    cost.clear();
    tutor.clearTokens();
    usage.forEach(item -> {
      BudgetKey key = new BudgetKey(item.organizationId(), item.function());
      calls.put(key, (int) Math.min(item.calls(), Integer.MAX_VALUE));
      cost.put(key, item.costUsd());
      tutor.record(item.function(), item.organizationId(), item.tokens());
    });
  }

  /** @param function función de IA a consultar
   * @return estado actual del presupuesto de la función en la organización de
   *     la llamada */
  public synchronized Snapshot snapshot(ModelFunction function) {
    rollover();
    BudgetKey key = key(function);
    return new Snapshot(function, period, calls.getOrDefault(key, 0), cost.getOrDefault(key, BigDecimal.ZERO),
        effectiveLimit(function, tutorPolicy(function)));
  }

  private BudgetKey key(ModelFunction function) {
    return new BudgetKey(organizations.organizationId().orElse(null), function);
  }

  private void rollover() {
    LocalDate today = LocalDate.now(clock.withZone(ZoneOffset.UTC));
    if (!today.equals(period)) {
      period = today;
      calls.clear();
      cost.clear();
      tutor.reset();
    }
  }
}
