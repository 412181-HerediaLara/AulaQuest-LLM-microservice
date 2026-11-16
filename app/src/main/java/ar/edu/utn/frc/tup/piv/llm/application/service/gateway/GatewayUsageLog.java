package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import ar.edu.utn.frc.tup.piv.llm.application.model.AiCallEntry;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiEnabledPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiModePort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Registro de costo/latencia/errores de cada llamada al gateway (EP-02).
 * Persiste cada llamada en {@code ai_call_log} con costo exacto y la deja en un
 * buffer en memoria de las últimas 500 para el endpoint de uso reciente.
 * Tokens estimados (chars/4) si el proveedor no los informa. Nunca guarda
 * prompts ni respuestas. Publica métricas Micrometer `llm.gateway.*`. */
@Component
public class GatewayUsageLog {
  /** Cantidad máxima de llamadas recientes retenidas en el buffer. */
  static final int CAPACITY = 500;
  /** Caracteres estimados por token, usado cuando el proveedor no informa el uso
   * real. */
  private static final int ESTIMATED_CHARS_PER_TOKEN = 4;
  /** Logger de fallos al persistir; nunca incluye contenido de pedidos ni respuestas. */
  private static final Logger LOG = LoggerFactory.getLogger(GatewayUsageLog.class);
  /** Largo de la columna {@code request_id} de {@code ai_call_log}. */
  private static final int MAX_STORED_REQUEST_ID = 200;
  /** Clave del tag Micrometer para la función de IA. */
  private static final String TAG_FUNCTION = "function";
  /** Buffer circular en memoria de las últimas {@link #CAPACITY} llamadas. */
  private final Deque<CallRecord> records = new ArrayDeque<>();
  /** Registro Micrometer opcional; {@code null} si no hay uno configurado. */
  private final MeterRegistry meters;
  /** Calculadora del costo exacto de cada llamada. */
  private final AiCallCostCalculator calculator;
  /** Escritor del registro persistente, o {@code null} sin base. */
  private final AiCallLogWriter writer;
  /** El modo durable reemplaza la escritura legacy, sin cambiar métricas. */
  private boolean durableObservation;
  /** Dato "el curso usa IA", o {@code null} si no hay fuente. */
  private final CourseAiEnabledPort courseAi;
  /** Modo efectivo de IA del curso, o {@code null} si no hay fuente. */
  private final CourseAiModePort courseModes;
  /** Organización del llamador, o {@code null} si no hay fuente. */
  private final OrganizationScopeContext organizations;

  /** Resultado final de una llamada al gateway, para métricas y auditoría. */
  public enum Outcome {
    /** El proveedor respondió y el resultado pasó la validación. */
    OK,
    /** La llamada agotó el timeout en todos los intentos. */
    TIMEOUT,
    /** El proveedor respondió pero el resultado no pasó la validación del caso
     * de uso. */
    INVALID_RESPONSE,
    /** The client cancelled a streamed call: neutral for breakers and fallback, not a
     * provider failure. */
    CANCELLED,
    /** El proveedor falló (error transitorio) en todos los intentos. */
    PROVIDER_ERROR,
    /** El circuit breaker del proveedor estaba abierto: no se llegó. */
    BREAKER_OPEN,
    /** La función ya había agotado su presupuesto diario: no se llegó a invocar. */
    BUDGET_EXCEEDED,
    /** El almacén de claves (Vault) no respondió: no se llegó al proveedor (HU 10088). */
    SECRET_STORE_UNAVAILABLE,
    /** The request exceeded the deployment's size limit: rejected by the
     * provider
     * (HTTP 413 or context length) or by the pre-call guard, then never
     * retried. */
    REQUEST_TOO_LARGE
  }

  /** Identidad de una llamada terminada.
   * @param at instante de finalización
   * @param function función invocada
   * @param provider proveedor usado
   * @param model modelo usado
   * @param organizationId organización de la llamada, o {@code null} */
  public record CallRecordIdentity(
      Instant at, ModelFunction function, String provider, String model, UUID organizationId) { }

  /** @param latencyMs latencia observada
   * @param outcome resultado de la llamada
   * @param inputTokens tokens de entrada
   * @param outputTokens tokens de salida
   * @param costUsd costo calculado
   * @param attempts intentos realizados */
  public record CallRecordMetrics(
      long latencyMs,
      Outcome outcome,
      int inputTokens,
      int outputTokens,
      BigDecimal costUsd,
      int attempts) { }

  /** Llamada terminada, retenida para métricas y auditoría.
   * @param identity identidad de la llamada
   * @param metrics métricas observadas */
  public record CallRecord(
      @JsonUnwrapped CallRecordIdentity identity, @JsonUnwrapped CallRecordMetrics metrics) {
    /** @return instante de finalización */
    public Instant at() {
      return identity.at();
    }
    /** @return función invocada */
    public ModelFunction function() {
      return identity.function();
    }
    /** @return proveedor usado */
    public String provider() {
      return identity.provider();
    }
    /** @return modelo usado */
    public String model() {
      return identity.model();
    }
    /** @return latencia observada */
    public long latencyMs() {
      return metrics.latencyMs();
    }
    /** @return resultado de la llamada */
    public Outcome outcome() {
      return metrics.outcome();
    }
    /** @return tokens de entrada */
    public int inputTokens() {
      return metrics.inputTokens();
    }
    /** @return tokens de salida */
    public int outputTokens() {
      return metrics.outputTokens();
    }
    /** @return costo calculado */
    public BigDecimal costUsd() {
      return metrics.costUsd();
    }
    /** @return intentos realizados */
    public int attempts() {
      return metrics.attempts();
    }
  }

  /** Identidad de las métricas agregadas.
   * @param function función resumida */
  public record SummaryIdentity(ModelFunction function) { }

  /** @param calls llamadas totales
   * @param errors llamadas fallidas
   * @param inputTokens tokens de entrada
   * @param outputTokens tokens de salida
   * @param costUsd costo acumulado
   * @param avgLatencyMs latencia media */
  public record SummaryMetrics(
      long calls,
      long errors,
      int inputTokens,
      int outputTokens,
      BigDecimal costUsd,
      double avgLatencyMs) { }

  /** Métricas agregadas para una función de IA.
   * @param identity identidad de la función
   * @param metrics totales agregados */
  public record Summary(
      @JsonUnwrapped SummaryIdentity identity, @JsonUnwrapped SummaryMetrics metrics) {
    /** @return función resumida */
    public ModelFunction function() {
      return identity.function();
    }
    /** @return llamadas totales */
    public long calls() {
      return metrics.calls();
    }
    /** @return llamadas fallidas */
    public long errors() {
      return metrics.errors();
    }
    /** @return tokens de entrada */
    public int inputTokens() {
      return metrics.inputTokens();
    }
    /** @return tokens de salida */
    public int outputTokens() {
      return metrics.outputTokens();
    }
    /** @return costo acumulado */
    public BigDecimal costUsd() {
      return metrics.costUsd();
    }
    /** @return latencia media */
    public double avgLatencyMs() {
      return metrics.avgLatencyMs();
    }
  }

  /** Crea el registro sin publicar métricas Micrometer, sin persistencia y con los
   * precios por defecto. */
  public GatewayUsageLog() {
    this(null, new GatewayProperties());
  }

  /** @param metersParam registro Micrometer, o {@code null} si no hay uno
   * @param properties configuración con los precios por proveedor */
  public GatewayUsageLog(MeterRegistry metersParam, GatewayProperties properties) {
    this(metersParam, new AiCallCostCalculator(properties, null), null, null);
  }

  /** @param metersParam registro Micrometer, o {@code null} si no hay uno
   * @param calculatorParam calculadora del costo exacto
   * @param writerParam escritor del registro, o {@code null} si no hay base
   * @param courseAiParam dato "el curso usa IA", o {@code null} */
  public GatewayUsageLog(
      @Autowired(required = false) MeterRegistry metersParam,
      AiCallCostCalculator calculatorParam,
      @Autowired(required = false) AiCallLogWriter writerParam,
      @Autowired(required = false) CourseAiEnabledPort courseAiParam) {
    this(metersParam, calculatorParam, writerParam, courseAiParam, null, false);
  }

  /** @param metersParam métricas
   * @param calculatorParam cálculo legacy
   * @param writerParam escritor legacy
   * @param courseAiParam dato de curso
   * @param observationParam habilitación del único escritor durable */
  public GatewayUsageLog(
      MeterRegistry metersParam,
      AiCallCostCalculator calculatorParam,
      AiCallLogWriter writerParam,
      CourseAiEnabledPort courseAiParam,
      boolean observationParam) {
    this(metersParam, calculatorParam, writerParam, courseAiParam, null, observationParam);
  }

  /** @param metersParam registro Micrometer, o {@code null} si no hay uno
   * @param calculatorParam calculadora del costo exacto
   * @param writerParam escritor del registro, o {@code null} si no hay base
   * @param courseAiParam dato "el curso usa IA", o {@code null}
   * @param courseModesParam modo efectivo del curso, o {@code null} */
  public GatewayUsageLog(
      MeterRegistry metersParam,
      AiCallCostCalculator calculatorParam,
      AiCallLogWriter writerParam,
      CourseAiEnabledPort courseAiParam,
      CourseAiModePort courseModesParam) {
    this(metersParam, calculatorParam, writerParam, courseAiParam, courseModesParam, false);
  }

  /** @param metersParam métricas
   * @param calculatorParam cálculo legacy
   * @param writerParam escritor legacy
   * @param courseAiParam dato de curso
   * @param courseModesParam modo efectivo del curso
   * @param observationParam habilitación del único escritor durable */
  public GatewayUsageLog(MeterRegistry metersParam, AiCallCostCalculator calculatorParam, AiCallLogWriter writerParam,
      CourseAiEnabledPort courseAiParam, CourseAiModePort courseModesParam, boolean observationParam) {
    this(metersParam, calculatorParam, writerParam, courseAiParam, courseModesParam, observationParam, null);
  }

  // Constructor que usa Spring: suma la organización del llamador. Es de paquete
  // para no exceder los parámetros públicos.
  @Autowired
  GatewayUsageLog(@Autowired(required = false) MeterRegistry metersParam,
      AiCallCostCalculator calculatorParam, @Autowired(required = false) AiCallLogWriter writerParam,
      @Autowired(required = false) CourseAiEnabledPort courseAiParam,
      @Autowired(required = false) CourseAiModePort courseModesParam,
      @org.springframework.beans.factory.annotation.Value("${llm.gateway.economy.observation-enabled:false}") boolean observationParam,
      @Autowired(required = false) OrganizationScopeContext organizationsParam) {
    this.meters = metersParam;
    this.calculator = calculatorParam;
    this.writer = writerParam;
    this.courseAi = courseAiParam;
    this.courseModes = courseModesParam;
    this.durableObservation = observationParam;
    this.organizations = organizationsParam;
  }

  /** @param text texto a estimar (prompt o respuesta)
   * @return tokens estimados a razón de {@value #ESTIMATED_CHARS_PER_TOKEN}
   *     caracteres por token */
  public static int estimateTokens(String text) {
    return text == null
        ? 0
        : (text.length() + ESTIMATED_CHARS_PER_TOKEN - 1) / ESTIMATED_CHARS_PER_TOKEN;
  }

  /** @param provider proveedor invocado
   * @param inputTokens tokens de entrada consumidos
   * @param outputTokens tokens de salida consumidos
   * @return costo en USD según el precio configurado por proveedor */
  public BigDecimal costOf(String provider, int inputTokens, int outputTokens) {
    return costOf(provider, null, inputTokens, outputTokens);
  }

  /** @param provider proveedor invocado
   * @param model modelo invocado, o {@code null} si no se conoce
   * @param inputTokens tokens de entrada consumidos
   * @param outputTokens tokens de salida consumidos
   * @return costo en USD, con el precio del modelo si está configurado */
  public BigDecimal costOf(String provider, String model, int inputTokens, int outputTokens) {
    return calculator.cost(provider, model, inputTokens, outputTokens);
  }

  /** Identidad de una llamada para registrar su uso.
   * @param function función invocada
   * @param provider proveedor usado
   * @param model modelo usado
   * @param credentialId key usada, o {@code null} si no se conoce
   * @param credentialScope alcance de la key usada, o {@code null} si no se conoce */
  public record CallIdentity(ModelFunction function, String provider, String model, UUID credentialId,
      String credentialScope) {
    /** Compatible constructor without a scope snapshot.
     * @param functionParam función invocada
     * @param providerParam proveedor usado
     * @param modelParam modelo usado
     * @param credentialIdParam key usada, o {@code null} si no se conoce */
    public CallIdentity(ModelFunction functionParam, String providerParam, String modelParam,
        UUID credentialIdParam) {
      this(functionParam, providerParam, modelParam, credentialIdParam, null);
    }
    /** Sin key conocida.
     * @param functionParam función invocada
     * @param providerParam proveedor usado
     * @param modelParam modelo usado */
    public CallIdentity(ModelFunction functionParam, String providerParam, String modelParam) {
      this(functionParam, providerParam, modelParam, null);
    }
  }

  // Métricas de una llamada para registrar su uso.
  /** @param latencyMs latencia observada
   * @param outcome resultado de la llamada
   * @param inputTokens tokens de entrada
   * @param outputTokens tokens de salida
   * @param attempts intentos realizados
   * @param charged si descontó del presupuesto aunque no sea OK */
  public record CallMetrics(
      long latencyMs,
      Outcome outcome,
      int inputTokens,
      int outputTokens,
      int attempts,
      boolean charged) {
    /** Llamada que solo descuenta del presupuesto si termina OK.
     * @param latencyMsParam latencia observada
     * @param outcomeParam resultado de la llamada
     * @param inputTokensParam tokens de entrada
     * @param outputTokensParam tokens de salida
     * @param attemptsParam intentos realizados */
    public CallMetrics(
        long latencyMsParam,
        Outcome outcomeParam,
        int inputTokensParam,
        int outputTokensParam,
        int attemptsParam) {
      this(latencyMsParam, outcomeParam, inputTokensParam, outputTokensParam, attemptsParam, false);
    }
  }

  /** Resultado de una llamada para registrar su uso.
   * @param identity identidad de la llamada
   * @param metrics métricas observadas */
  public record CallOutcome(CallIdentity identity, CallMetrics metrics) { }

  /** Registra una llamada usando el alcance explícito del productor, si existe.
   * @param call resultado de la llamada */
  public void record(CallOutcome call) {
    record(call, AiCallScope.current());
  }

  /** Registra una llamada, la persiste y publica métricas si hay Micrometer.
   * @param call resultado de la llamada
   * @param attribution dominio, curso y usuario de la llamada */
  public void record(CallOutcome call, AiCallAttribution attribution) {
    BigDecimal exactCost =
        call.metrics().outcome() == Outcome.OK || call.metrics().charged()
            ? calculator.cost(
                call.identity().provider(),
                call.identity().model(),
                call.metrics().inputTokens(),
                call.metrics().outputTokens())
            : BigDecimal.ZERO;
    double meterCost = exactCost.doubleValue();
    var rec =
        new CallRecord(
            new CallRecordIdentity(
                Instant.now(),
                call.identity().function(),
                call.identity().provider(),
                call.identity().model(),
                currentOrganization()),
            new CallRecordMetrics(
                call.metrics().latencyMs(),
                call.metrics().outcome(),
                call.metrics().inputTokens(),
                call.metrics().outputTokens(),
                exactCost,
                call.metrics().attempts()));
    synchronized (records) {
      if (records.size() == CAPACITY) {
        records.removeFirst();
      }
      records.addLast(rec);
    }
    persist(call, attribution, exactCost);
    if (meters != null) {
      String fn = call.identity().function().name().toLowerCase(java.util.Locale.ROOT);
      if (attribution.domain() == ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain.UNATTRIBUTED) {
        meters.counter("llm.gateway.unattributed", TAG_FUNCTION, fn).increment();
      }
      String prov = providerOrUnknown(call);
      String mdl = modelOrUnknown(call);
      meters
          .counter("llm.gateway.calls", TAG_FUNCTION, fn, "outcome", call.metrics().outcome().name())
          .increment();
      meters
          .timer("llm.gateway.latency", TAG_FUNCTION, fn)
          .record(Duration.ofMillis(call.metrics().latencyMs()));
      if (meterCost > 0) {
        meters
            .counter("llm.gateway.cost.usd", TAG_FUNCTION, fn, "provider", prov, "model", mdl)
            .increment(meterCost);
      }
      int inTok = call.metrics().inputTokens();
      int outTok = call.metrics().outputTokens();
      if (inTok > 0) {
        meters
            .counter(
                "llm.gateway.tokens",
                TAG_FUNCTION, fn, "provider", prov, "model", mdl, "direction", "input")
            .increment(inTok);
      }
      if (outTok > 0) {
        meters
            .counter(
                "llm.gateway.tokens",
                TAG_FUNCTION, fn, "provider", prov, "model", mdl, "direction", "output")
            .increment(outTok);
      }
    }
  }

  private void persist(CallOutcome call, AiCallAttribution attribution, BigDecimal exactCost) {
    if (writer == null || durableObservation) {
      return;
    }
    try {
      writer.write(
          new AiCallEntry(
              Instant.now(),
              new AiCallEntry.Call(
                  call.identity().function(), providerOrUnknown(call), modelOrUnknown(call),
                  call.identity().credentialId(),
                  // Se captura acá: el contexto no cruza al hilo del escritor.
                  organizations == null ? null : organizations.organizationId().orElse(null),
                  call.identity().credentialScope(),
                  RoutingReasonScope.current().orElse(null)),
              attribution,
              courseAiEnabled(attribution.courseCohortId()),
              new AiCallEntry.Measure(
                  call.metrics().inputTokens(),
                  call.metrics().outputTokens(),
                  exactCost,
                  call.metrics().latencyMs(),
                  call.metrics().outcome().name(),
                  call.metrics().attempts(),
                  CachedTokensScope.take()),
              currentTrace()));
    } catch (RuntimeException exception) {
      // Es observabilidad: un fallo al persistir no rompe la llamada de IA.
      LOG.warn(
          "No se pudo persistir la llamada de IA function={} outcome={}",
          call.identity().function(),
          call.metrics().outcome(),
          exception);
    }
  }

  /** @param courseCohortId curso de la llamada, o {@code null}
   * @return si el curso usa IA; nulo sin curso, y verdadero si se desconoce */
  private Boolean courseAiEnabled(UUID courseCohortId) {
    if (courseCohortId == null) {
      return null;
    }
    if (courseModes != null) {
      CourseAiMode mode = courseModes.modeOf(courseCohortId);
      return mode == CourseAiMode.AI_ENABLED ? Boolean.TRUE : mode == CourseAiMode.NO_AI ? Boolean.FALSE : null;
    }
    // «Sin dato» se registra como true a propósito: es solo la etiqueta del
    // registro, para que los reportes no oculten consumo real. No decide el
    // camino; para eso CourseAiModePort resuelve «sin dato» como UNKNOWN.
    return courseAi == null || courseAi.findAiEnabled(courseCohortId).orElse(true);
  }

  private static String providerOrUnknown(CallOutcome call) {
    return call.identity().provider() != null ? call.identity().provider() : "unknown";
  }

  private static String modelOrUnknown(CallOutcome call) {
    return call.identity().model() != null ? call.identity().model() : "unknown";
  }

  private static AiCallEntry.Trace currentTrace() {
    String requestId = MDC.get(TraceContext.REQUEST_ID_MDC_KEY);
    if (requestId != null && requestId.length() > MAX_STORED_REQUEST_ID) {
      requestId = requestId.substring(0, MAX_STORED_REQUEST_ID);
    }
    return new AiCallEntry.Trace(requestId, MDC.get(TraceContext.TRACEPARENT_MDC_KEY));
  }

  /** @param limit cantidad máxima de registros recientes a devolver
   * @return las últimas {@code limit} llamadas registradas, de más antigua */
  public List<CallRecord> recent(int limit) {
    synchronized (records) {
      // Solo las llamadas de la organización de quien consulta.
      var all = records.stream().filter(this::ofCurrentOrganization).toList();
      return all.subList(Math.max(0, all.size() - limit), all.size());
    }
  }

  private UUID currentOrganization() {
    return organizations == null ? null : organizations.organizationId().orElse(null);
  }

  private boolean ofCurrentOrganization(CallRecord record) {
    return java.util.Objects.equals(record.identity().organizationId(), currentOrganization());
  }

  /** @return uso agregado por función de IA de la organización de quien consulta */
  public List<Summary> summary() {
    Map<ModelFunction, List<CallRecord>> by = new EnumMap<>(ModelFunction.class);
    synchronized (records) {
      records.forEach(
          r -> {
            if (ofCurrentOrganization(r)) {
              by.computeIfAbsent(r.identity().function(), k -> new ArrayList<>()).add(r);
            }
          });
    }
    return by.entrySet().stream()
        .map(
            e -> {
              var rs = e.getValue();
              return new Summary(
                  new SummaryIdentity(e.getKey()),
                  new SummaryMetrics(
                      rs.size(),
                      rs.stream().filter(r -> r.metrics().outcome() != Outcome.OK).count(),
                      rs.stream().mapToInt(r -> r.metrics().inputTokens()).sum(),
                      rs.stream().mapToInt(r -> r.metrics().outputTokens()).sum(),
                      rs.stream().map(r -> r.metrics().costUsd()).reduce(BigDecimal.ZERO, BigDecimal::add),
                      rs.stream().mapToLong(r -> r.metrics().latencyMs()).average().orElse(0)));
            })
        .toList();
  }
}
