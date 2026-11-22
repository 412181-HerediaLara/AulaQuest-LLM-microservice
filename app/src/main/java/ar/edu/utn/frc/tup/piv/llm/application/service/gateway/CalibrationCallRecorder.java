package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import ar.edu.utn.frc.tup.piv.llm.application.model.AiCallEntry;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationCallEntry;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import java.math.BigDecimal;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Registra en {@code ai_call_log} cada llamada lógica de calibración que no
 * pasa por la observación física (esa ya deja su fila por intento). Solo
 * metadatos: nunca prompt, respuesta ni secretos. La fila nunca cuenta para
 * topes, presupuestos ni cuotas. */
@Component
public class CalibrationCallRecorder {
  /** Logger de fallos; no incluye texto de pedidos ni respuestas. */
  private static final Logger LOG = LoggerFactory.getLogger(CalibrationCallRecorder.class);
  /** Escritor del registro de llamadas. */
  private final AiCallLogWriter writer;
  /** Costo exacto por modelo, con la misma tarifa que el resto de las llamadas.
   */
  private final GatewayUsageLog usage;
  /** Organización del llamador, capturada en el hilo que llama. */
  private final OrganizationScopeContext organizations;

  /** @param writerParam escritor del registro de llamadas
   * @param usageParam calculadora de costo exacto
   * @param organizationsParam organización del contexto */
  @Autowired
  public CalibrationCallRecorder(AiCallLogWriter writerParam, GatewayUsageLog usageParam,
      OrganizationScopeContext organizationsParam) {
    this.writer = writerParam;
    this.usage = usageParam;
    this.organizations = organizationsParam;
  }

  /** Resultado de una llamada lógica de calibración.
   * @param inputTokens tokens de entrada; cero si no hay medición
   * @param outputTokens tokens de salida; cero si no hay medición
   * @param latencyMs latencia total de la llamada lógica, con reintentos
   * @param outcome resultado: {@code OK} o la categoría de la falla
   * @param attempts intentos hechos, incluido el primero */
  public record Result(int inputTokens, int outputTokens, long latencyMs, String outcome, int attempts) { }

  /** Registra una llamada lógica terminada, sin alumno; nunca lanza.
   * @param provider proveedor usado
   * @param model modelo usado
   * @param result tokens, latencia, resultado e intentos de la llamada */
  public void record(String provider, String model, Result result) {
    try {
      var scope = AiCallScope.current();
      // Calibración nunca atribuye alumno: user_id queda nulo siempre.
      var attribution = new AiCallAttribution(scope.domain(), scope.courseCohortId(), null,
          scope.routingReason());
      BigDecimal cost = usage.costOf(provider, model, result.inputTokens(), result.outputTokens());
      writer.writeCalibration(new CalibrationCallEntry(
          Instant.now(),
          provider,
          model,
          attribution,
          organizations == null ? null : organizations.organizationId().orElse(null),
          new AiCallEntry.Measure(result.inputTokens(), result.outputTokens(), cost, result.latencyMs(),
              result.outcome(), result.attempts()),
          new AiCallEntry.Trace(MDC.get(TraceContext.REQUEST_ID_MDC_KEY),
              MDC.get(TraceContext.TRACEPARENT_MDC_KEY))));
    } catch (RuntimeException failure) {
      LOG.warn("No se pudo preparar el registro de la llamada de calibración outcome={}", result.outcome(), failure);
    }
  }

  /** Constructor de compatibilidad para pruebas sin contexto de organización.
   * @param writerParam escritor
   * @param usageParam calculadora de costo */
  public CalibrationCallRecorder(AiCallLogWriter writerParam, GatewayUsageLog usageParam) {
    this(writerParam, usageParam, null);
  }
}
