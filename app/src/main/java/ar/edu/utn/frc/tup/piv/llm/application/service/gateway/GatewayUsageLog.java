package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.application.model.InvocationUsageContext;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Registro de costo/latencia/errores de cada llamada al gateway (EP-02, KPI de
 * observabilidad). MOCK: buffer en memoria de las últimas 500 llamadas, tokens
 * estimados (chars/4) y precios por 1k tokens hardcodeados. Nunca guarda el
 * contenido de prompts ni respuestas. Publica métricas Micrometer
 * `llm.gateway.calls` / `llm.gateway.latency` / `llm.gateway.cost.usd` por
 * función. */
@Component
public class GatewayUsageLog {
  /** Cantidad máxima de llamadas recientes retenidas en el buffer. */
  static final int CAPACITY = 500;
  /** Caracteres estimados por token, usado cuando el proveedor no informa el uso
   * real. */
  private static final int ESTIMATED_CHARS_PER_TOKEN = 4;
  /** Unidad de tokens sobre la que se expresan los precios por proveedor (por
   * 1000 tokens). */
  private static final double PRICING_UNIT_TOKENS = 1000.0;
  /** Clave del tag Micrometer para la función de IA. */
  private static final String TAG_FUNCTION = "function";
  /** Buffer circular en memoria de las últimas {@link #CAPACITY} llamadas. */
  private final Deque<CallRecord> records = new ArrayDeque<>();
  /** Registro Micrometer opcional; {@code null} si no hay uno configurado. */
  private final MeterRegistry meters;
  /** Precio en USD por cada 1000 tokens, por proveedor. */
  private final Map<String, Double> usdPer1kTokens;

  /** Resultado final de una llamada al gateway, para métricas y auditoría. */
  public enum Outcome {
    /** El proveedor respondió y el resultado pasó la validación. */
    OK,
    /** La llamada agotó el timeout en todos los intentos. */
    TIMEOUT,
    /** El proveedor respondió pero el resultado no pasó la validación del caso
     * de uso. */
    INVALID_RESPONSE,
    /** El proveedor falló (error transitorio) en todos los intentos. */
    PROVIDER_ERROR,
    /** El circuit breaker del proveedor estaba abierto: no se llegó. */
    BREAKER_OPEN,
    /** La función ya había agotado su presupuesto diario: no se llegó a invocar. */
    BUDGET_EXCEEDED
  }

  /** Identidad de una llamada terminada.
   * @param at instante de finalización
   * @param function función invocada
   * @param provider proveedor usado
   * @param model modelo usado */
  public record CallRecordIdentity(Instant at, ModelFunction function, String provider, String model) { }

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
      double costUsd,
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
    public double costUsd() {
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
      double costUsd,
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
    public double costUsd() {
      return metrics.costUsd();
    }
    /** @return latencia media */
    public double avgLatencyMs() {
      return metrics.avgLatencyMs();
    }
  }

  /** Crea el registro sin publicar métricas Micrometer y con los precios por
   * defecto. */
  public GatewayUsageLog() {
    this(null, new GatewayProperties());
  }

  /** @param metersParam registro Micrometer, o {@code null} si no hay uno
   * @param properties configuración con los precios por proveedor */
  @Autowired
  public GatewayUsageLog(
      @Autowired(required = false) MeterRegistry metersParam, GatewayProperties properties) {
    this.meters = metersParam;
    this.usdPer1kTokens = properties.getPricing().getUsdPer1kTokens();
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
   * @return costo en USD, según el precio por 1000 tokens configurado */
  public double costOf(String provider, int inputTokens, int outputTokens) {
    double price =
        usdPer1kTokens.getOrDefault(
            provider == null ? "" : provider.toLowerCase(java.util.Locale.ROOT), 0.0);
    return (inputTokens + outputTokens) / PRICING_UNIT_TOKENS * price;
  }

  /** Identidad de una llamada para registrar su uso.
   * @param function función invocada
   * @param provider proveedor usado
   * @param model modelo usado */
  public record CallIdentity(ModelFunction function, String provider, String model) { }

  /** Métricas de una llamada para registrar su uso.
   * @param latencyMs latencia observada
   * @param outcome resultado de la llamada
   * @param inputTokens tokens de entrada
   * @param outputTokens tokens de salida
   * @param attempts intentos realizados */
  public record CallMetrics(
      long latencyMs, Outcome outcome, int inputTokens, int outputTokens, int attempts) { }

  /** Resultado de una llamada para registrar su uso.
   * @param identity identidad de la llamada
   * @param metrics métricas observadas
   * @param usageContext metadata opcional de atribución */
  public record CallOutcome(
      CallIdentity identity, CallMetrics metrics, InvocationUsageContext usageContext) {
    /**
     * Constructor compatible para invocaciones sin metadata de uso.
     *
     * @param identityParam identidad de la llamada
     * @param metricsParam métricas observadas
     */
    public CallOutcome(CallIdentity identityParam, CallMetrics metricsParam) {
      this(identityParam, metricsParam, InvocationUsageContext.empty());
    }
  }

  /** Registra una llamada y publica métricas si Micrometer está configurado.
   * @param call resultado de la llamada */
  public void record(CallOutcome call) {
    double cost =
        call.metrics().outcome() == Outcome.OK
            ? costOf(
                call.identity().provider(),
                call.metrics().inputTokens(),
                call.metrics().outputTokens())
            : 0.0;
    var rec =
        new CallRecord(
            new CallRecordIdentity(
                Instant.now(),
                call.identity().function(),
                call.identity().provider(),
                call.identity().model()),
            new CallRecordMetrics(
                call.metrics().latencyMs(),
                call.metrics().outcome(),
                call.metrics().inputTokens(),
                call.metrics().outputTokens(),
                cost,
                call.metrics().attempts()));
    synchronized (records) {
      if (records.size() == CAPACITY) {
        records.removeFirst();
      }
      records.addLast(rec);
    }
    if (meters != null) {
      String fn = call.identity().function().name().toLowerCase(java.util.Locale.ROOT);
      String prov = call.identity().provider() != null ? call.identity().provider() : "unknown";
      String mdl = call.identity().model() != null ? call.identity().model() : "unknown";
      meters
          .counter("llm.gateway.calls", TAG_FUNCTION, fn, "outcome", call.metrics().outcome().name())
          .increment();
      meters
          .timer("llm.gateway.latency", TAG_FUNCTION, fn)
          .record(Duration.ofMillis(call.metrics().latencyMs()));
      if (cost > 0) {
        meters
            .counter("llm.gateway.cost.usd", TAG_FUNCTION, fn, "provider", prov, "model", mdl)
            .increment(cost);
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

  /** @param limit cantidad máxima de registros recientes a devolver
   * @return las últimas {@code limit} llamadas registradas, de más antigua */
  public List<CallRecord> recent(int limit) {
    synchronized (records) {
      var all = new ArrayList<>(records);
      return all.subList(Math.max(0, all.size() - limit), all.size());
    }
  }

  /** @return uso agregado por función de IA sobre las llamadas actualmente */
  public List<Summary> summary() {
    Map<ModelFunction, List<CallRecord>> by = new EnumMap<>(ModelFunction.class);
    synchronized (records) {
      records.forEach(
          r -> by.computeIfAbsent(r.identity().function(), k -> new ArrayList<>()).add(r));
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
                      rs.stream().mapToDouble(r -> r.metrics().costUsd()).sum(),
                      rs.stream().mapToLong(r -> r.metrics().latencyMs()).average().orElse(0)));
            })
        .toList();
  }
}
