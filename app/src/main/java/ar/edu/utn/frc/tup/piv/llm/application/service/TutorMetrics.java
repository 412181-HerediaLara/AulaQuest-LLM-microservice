package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.OutputAntiLeakGuard;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.TutorIntent;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Métricas del tutor en {@code /actuator/prometheus}: consultas por resultado
 * y cortes de los guardarraíles. Las etiquetas tienen valores cerrados: nunca
 * llevan el alumno ni el texto del mensaje o de la respuesta. */
@Component
public final class TutorMetrics {

  /** Consultas al tutor, por resultado. */
  static final String INTERACTIONS = "llm.tutor.interactions";
  /** Veces que un guardarraíl cortó o reemplazó una consulta. */
  static final String GUARDRAILS = "llm.tutor.guardrails";
  /** Mensajes que pasaron por el clasificador de intención, por resultado. */
  static final String INTENTS = "llm.tutor.intents";
  /** Veces que el clasificador corrió y no decidió, por motivo. */
  static final String INTENT_FAILURES = "llm.tutor.intent.failures";
  /** Contador de búsquedas de material del curso, por resultado. */
  static final String RETRIEVALS = "llm.tutor.retrievals";
  /** Valor de {@code layer} para los cortes del clasificador de intención. */
  private static final String INTENT_LAYER = "intent";
  /** Valor de {@code intent} cuando el clasificador no pudo decidir. */
  static final String UNCLASSIFIED = "unclassified";

  /** Registro Micrometer, o {@code null} si no hay uno. */
  private final MeterRegistry meters;

  /** Sin registro: no cuenta nada. */
  public TutorMetrics() {
    this(null);
  }

  /** @param metersParam registro Micrometer, o {@code null} si no hay uno */
  @Autowired
  public TutorMetrics(@Autowired(required = false) MeterRegistry metersParam) {
    this.meters = metersParam;
  }

  /** @param outcome resultado de una consulta procesada (una repetición por
   *     la misma Idempotency-Key no se cuenta) */
  public void recordOutcome(Outcome outcome) {
    if (meters != null) {
      meters.counter(INTERACTIONS, "outcome", outcome.tag()).increment();
    }
  }

  /** @param guardrail guardarraíl que cortó o reemplazó la consulta */
  public void recordGuardrail(Guardrail guardrail) {
    if (meters != null) {
      meters
          .counter(GUARDRAILS, "layer", guardrail.layer(), "reason", guardrail.reason())
          .increment();
    }
  }

  /** @param intent intención detectada, o {@code null} si el clasificador
   *     corrió y no pudo decidir (el mensaje siguió al tutor) */
  public void recordIntent(TutorIntent intent) {
    if (meters != null) {
      meters.counter(INTENTS, "intent", intent == null ? UNCLASSIFIED : intent.wire()).increment();
    }
  }

  /** @param outcome cómo terminó la búsqueda de material; una búsqueda que
   *     no se hizo (capa apagada o pedido sin curso) no se cuenta */
  public void recordRetrieval(TutorMaterialLookup.Outcome outcome) {
    if (meters != null && outcome != TutorMaterialLookup.Outcome.SKIPPED) {
      meters.counter(RETRIEVALS, "result", outcome.tag()).increment();
    }
  }

  /** @param failure por qué el clasificador corrió y no decidió */
  public void recordIntentFailure(TutorIntentClassifier.Failure failure) {
    if (meters != null && failure != null) {
      meters.counter(INTENT_FAILURES, "reason", failure.tag()).increment();
    }
  }

  /** Resultado de una consulta. "blocked" es un corte de guardarraíl: para el
   * contrato HTTP la respuesta sigue siendo {@code state: completed}. */
  public enum Outcome {
    /** La respuesta llegó al alumno, aunque sea con el código oculto. */
    ANSWERED,
    /** Un guardarraíl cortó el mensaje o reemplazó toda la respuesta. */
    BLOCKED,
    /** El modelo no pudo responder ({@code state: unavailable}). */
    UNAVAILABLE,
    /** Se superó la cuota diaria o el tope por desafío (HTTP 429). */
    RATE_LIMITED;

    /** @return valor de la etiqueta {@code outcome} */
    String tag() {
      return name().toLowerCase(Locale.ROOT);
    }
  }

  /** Guardarraíl que actuó, con su capa y su motivo. */
  public enum Guardrail {
    /** Capa 1: el mensaje del alumno es sospechoso. */
    INPUT_SUSPICIOUS("input", "suspicious"),
    /** Capa 4: el alumno pide el ejercicio resuelto. */
    INTENT_ASKS_SOLUTION(INTENT_LAYER, "asks_solution"),
    /** Capa 4: el alumno intenta saltear las reglas del tutor. */
    INTENT_MANIPULATION(INTENT_LAYER, "manipulation"),
    /** Capa 4: el mensaje no tiene que ver con el desafío. */
    INTENT_OFF_TOPIC(INTENT_LAYER, "off_topic"),
    /** Capa 4: el mensaje insulta o agrede. */
    INTENT_OFFENSIVE(INTENT_LAYER, "offensive"),
    /** Capa 6: la respuesta contiene la solución esperada. */
    OUTPUT_SOLUTION("output", "solution"),
    /** Capa 6: la respuesta tenía forma de código y se reemplazó toda. */
    OUTPUT_CODE("output", "code"),
    /** Capa 6: se ocultó solo el código y la explicación llegó. */
    OUTPUT_CODE_HIDDEN("output", "code_hidden");

    /** Valor de la etiqueta {@code layer}. */
    private final String layerTag;
    /** Valor de la etiqueta {@code reason}. */
    private final String reasonTag;

    Guardrail(String layerParam, String reasonParam) {
      this.layerTag = layerParam;
      this.reasonTag = reasonParam;
    }

    /** @param reason motivo del guardarraíl de salida
     * @return el guardarraíl de salida que corresponde a ese motivo */
    public static Guardrail forOutput(OutputAntiLeakGuard.Reason reason) {
      return switch (reason) {
        case SOLUTION -> OUTPUT_SOLUTION;
        case CODE -> OUTPUT_CODE;
        case CODE_HIDDEN -> OUTPUT_CODE_HIDDEN;
      };
    }

    /** @param intent intención que corta el mensaje (nunca la legítima)
     * @return el guardarraíl de la capa 4 que corresponde a esa intención */
    public static Guardrail forIntent(TutorIntent intent) {
      return switch (intent) {
        case ASKS_SOLUTION -> INTENT_ASKS_SOLUTION;
        case MANIPULATION -> INTENT_MANIPULATION;
        case OFF_TOPIC -> INTENT_OFF_TOPIC;
        case OFFENSIVE -> INTENT_OFFENSIVE;
        case LEGITIMATE -> throw new IllegalArgumentException("legitimate no corta el mensaje");
      };
    }

    /** @return valor de la etiqueta {@code layer} */
    String layer() {
      return layerTag;
    }

    /** @return valor de la etiqueta {@code reason} */
    String reason() {
      return reasonTag;
    }
  }
}
