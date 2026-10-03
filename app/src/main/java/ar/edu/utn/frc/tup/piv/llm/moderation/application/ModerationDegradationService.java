package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.ModerationDecisionCommand;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ContextualClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.MessageContent;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecision;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecisionEnum;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationReasonCode;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ContextualModerationPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.DeterministicModerationPort;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/** Orquestador de degradación y resiliencia de moderación (T3 de LLM-S13-H01): -
 * Ejecuta primero los detectores deterministas en RAM (&lt; 5 ms). - Si hay
 * infracción clara (spam, ofuscación, insulto evidente), emite BLOCK inmediato.
 * - Si el caso es dudoso/sospechoso, invoca al clasificador contextual
 * protegido por Resilience4j Circuit Breaker. - Ante fallo o circuito abierto,
 * aplica Fallback Fail-Safe: - Registra métrica Micrometer. */
@Service
// EP-08 H03-08: fuera de todo POST /decisions; se borra en H03-09.
@Deprecated(since = "EP-08")
public class ModerationDegradationService
    implements Function<ModerationDecisionCommand, ModerationDecision> {

  /** Logger de la clase. */
  private static final Logger LOG = LoggerFactory.getLogger(ModerationDegradationService.class);

  /** Palabras/frases que disparan clasificación contextual por caso dudoso o
   * sospechoso. */
  private static final List<String> SUSPICIOUS_PATTERNS =
      List.of(
          "sospechoso",
          "dudoso",
          "revisar",
          "amenaza",
          "te voy a buscar",
          "odio",
          "peligro",
          "acoso",
          "idiota",
          "tarado",
          "inutil",
          "gil",
          "morite");

  /** Motor determinista en RAM, usado para el corte temprano y el reaseguro en
   * el fallback. */
  private final DeterministicModerationPort deterministicEngine;
  /** Cliente del clasificador contextual externo (LLM). */
  private final ContextualModerationPort contextualClient;
  /** Circuit breaker que protege las llamadas al clasificador contextual. */
  private final CircuitBreaker circuitBreaker;
  /** Contador Micrometer de caídas a modo degradado. */
  private final Counter fallbackCounter;

  /** @param deterministicEngineParam motor determinista en RAM
   * @param contextualClientParam cliente del clasificador contextual externo
   * @param contextualCircuitBreaker circuit breaker que protege las llamadas
   * @param meterRegistry registro de métricas Micrometer, o {@code null} */
  @Autowired
  public ModerationDegradationService(
      DeterministicModerationPort deterministicEngineParam,
      ContextualModerationPort contextualClientParam,
      CircuitBreaker contextualCircuitBreaker,
      @Autowired(required = false) MeterRegistry meterRegistry) {
    this.deterministicEngine = deterministicEngineParam;
    this.contextualClient = contextualClientParam;
    this.circuitBreaker = contextualCircuitBreaker;

    MeterRegistry registry = meterRegistry != null ? meterRegistry : new SimpleMeterRegistry();
    this.fallbackCounter =
        Counter.builder("moderation_fallback_total")
            .description(
                "Total de caidas a modo degradado en moderacion ante fallas del clasificador"
                    + " contextual")
            .tag("reason", ModerationReasonCode.CONTEXTUAL_UNAVAILABLE)
            .register(registry);
  }

  /** Delega en {@link #evaluateWithResilience}. No pensado para extensión.
   * @param command datos del mensaje a evaluar
   * @return la decisión de moderación resultante */
  @Override
  public ModerationDecision apply(ModerationDecisionCommand command) {
    return evaluateWithResilience(command);
  }

  /** Ejecuta el flujo completo de degradación: determinista → discriminación de
   * sospecha → clasificador contextual con circuit breaker → fallback
   * fail-safe. No pensado para extensión: subclases deben preservar el orden de
   * las fases y la política anti fail-open.
   * @param command datos del mensaje a evaluar
   * @return la decisión de moderación resultante */
  public ModerationDecision evaluateWithResilience(ModerationDecisionCommand command) {
    long startTime = System.currentTimeMillis();
    MessageContent content = new MessageContent(command.text());
    String contentHash = content.getContentHash();

    // 1. Fase determinista en RAM (< 5 ms): corte temprano en infracciones evidentes
    ModerationDecision deterministicDecision =
        deterministicEngine.evaluate(command.messageId(), command.text(), command.courseId());

    if (deterministicDecision.getDecision() == ModerationDecisionEnum.BLOCK) {
      LOG.info(
          "Mensaje '{}' bloqueado inmediatamente por detector determinista '{}' en RAM",
          command.messageId(),
          deterministicDecision.getReasonCode());
      return deterministicDecision;
    }

    // 2. Discriminación de caso dudoso / sospechoso vs mensaje evidentemente limpio
    boolean suspicious = isSuspicious(command.text(), command.contextFlags());

    if (!suspicious) {
      // Mensaje limpio y sin sospecha: emitir ALLOW determinista
      long latency = Math.max(1, System.currentTimeMillis() - startTime);
      return ModerationDecision.allow(
          command.messageId(), ModerationReasonCode.CLEAN, "deterministic", latency, contentHash);
    }

    // 3. Caso dudoso: requiere clasificación contextual externa con Circuit Breaker
    LOG.info(
        "Mensaje '{}' marcado como caso dudoso/sospechoso. Consultando clasificador contextual"
            + " externo...",
        command.messageId());

    try {
      ContextualClassificationResult contextualResult =
          circuitBreaker.executeSupplier(() -> contextualClient.classify(command.text()));

      long totalLatency = Math.max(1, System.currentTimeMillis() - startTime);

      if (contextualResult.flagged()) {
        LOG.info(
            "Mensaje '{}' bloqueado por clasificador contextual (categoria='{}', score={})",
            command.messageId(),
            contextualResult.category(),
            contextualResult.score());
        return ModerationDecision.block(
            command.messageId(),
            new ModerationDecision.ClassifierRun(
                contextualResult.category() != null
                    ? contextualResult.category()
                    : ModerationReasonCode.CONTEXTUAL_BLOCK,
                "contextual",
                totalLatency),
            contentHash,
            UUID.randomUUID());
      } else {
        LOG.info(
            "Mensaje sospechoso '{}' verificado y aprobado por clasificador contextual",
            command.messageId());
        return ModerationDecision.allow(
            command.messageId(),
            ModerationReasonCode.CLEAN,
            "contextual",
            totalLatency,
            contentHash);
      }

    } catch (Throwable t) {
      // 4. Fallback Fail-Safe: Circuit Breaker OPEN, Timeout (> 300 ms) o Falla HTTP 5xx
      return executeFailSafeFallback(command, contentHash, startTime, t);
    }
  }

  /** Mecanismo de Fallback Fail-Safe ante caída o saturación del clasificador.
   * @param command datos del mensaje evaluado
   * @param contentHash hash del contenido del mensaje evaluado
   * @param startTime instante de inicio de la evaluación, en epoch millis
   * @param throwable causa de la caída del clasificador contextual
   * @return decisión de fallback (BLOCK por reaseguro, o PENDING_REVIEW) */
  private ModerationDecision executeFailSafeFallback(
      ModerationDecisionCommand command, String contentHash, long startTime, Throwable throwable) {

    long totalLatency = Math.max(1, System.currentTimeMillis() - startTime);

    // A. Registrar métrica de observabilidad Micrometer
    fallbackCounter.increment();

    LOG.warn(
        "DEGRADACION DE MODERACION activada para messageId='{}' (CircuitBreaker State: {}). Causa:"
            + " {}",
        command.messageId(),
        circuitBreaker.getState(),
        throwable.getMessage());

    // B. Reaseguro determinista: si el detector determinista detecta spam o
    // insulto, se BLOQUEA
    ModerationDecision deterministicRecheck =
        deterministicEngine.evaluate(command.messageId(), command.text(), command.courseId());
    if (deterministicRecheck.getDecision() == ModerationDecisionEnum.BLOCK) {
      return deterministicRecheck;
    }

    // C. POLÍTICA DE SEGURIDAD ESTRICTA:
    // Ante caída del modelo externo, NUNCA se responde ALLOW de manera
    // automática a mensajes dudosos. El veredicto es decision:
    // PENDING_REVIEW con classifier_used: fallback y degradation_reason:
    // CONTEXTUAL_UNAVAILABLE.
    LOG.warn(
        "Mensaje dudoso '{}' no pudo ser verificado por caída del modelo externo. Emitiendo"
            + " PENDING_REVIEW (anti fail-open)",
        command.messageId());

    return ModerationDecision.pendingReview(
        command.messageId(),
        new ModerationDecision.ClassifierRun(ModerationReasonCode.NEEDS_REVIEW, "fallback", totalLatency),
        contentHash,
        ModerationReasonCode.CONTEXTUAL_UNAVAILABLE);
  }

  /** Determina si un mensaje es un caso dudoso que requiere clasificación
   * contextual, por flags explícitos o por contener patrones sospechosos.
   * @param text texto del mensaje a evaluar
   * @param contextFlags flags de contexto adicionales de la evaluación
   * @return {@code true} si el mensaje debe pasar por clasificación */
  public boolean isSuspicious(String text, Map<String, Object> contextFlags) {
    if (contextFlags != null
        && (Boolean.TRUE.equals(contextFlags.get("suspicious"))
            || Boolean.TRUE.equals(contextFlags.get("needs_review"))
            || Boolean.TRUE.equals(contextFlags.get("requires_contextual_review"))
            || "dudoso".equalsIgnoreCase(String.valueOf(contextFlags.get("flag"))))) {
      return true;
    }
    if (text == null || text.isBlank()) {
      return false;
    }
    String lower = text.toLowerCase(Locale.ROOT);
    for (String pattern : SUSPICIOUS_PATTERNS) {
      if (lower.contains(pattern)) {
        return true;
      }
    }
    return false;
  }

  /** No pensado para extensión.
   * @return circuit breaker que protege las llamadas al clasificador */
  public CircuitBreaker getCircuitBreaker() {
    return circuitBreaker;
  }

  /** No pensado para extensión.
   * @return contador Micrometer de caídas a modo degradado */
  public Counter getFallbackCounter() {
    return fallbackCounter;
  }
}
