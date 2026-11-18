package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentMentionMetrics.NotebookGuardrail;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CodeLengthGuard;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.OutputAntiLeakGuard;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PromptLeakDetector;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Guardarraíl de salida del cuaderno del alumno (SDD 19, F8): antes de
 * publicar una respuesta comprueba que no repita las instrucciones del
 * sistema y que no lleve más código que unos fragmentos. Que el agente no
 * escriba programas completos deja de depender solo del prompt. */
final class NotebookReplyGuard {
  /** Lo que ve el alumno si la respuesta repetía las instrucciones del sistema. */
  static final String LEAK_REPLY =
      "Eso no te lo puedo compartir. ¿Seguimos con lo que dicen tus fuentes?";
  /** Registro de diagnóstico; nunca incluye la respuesta ni el prompt. */
  private static final Logger LOG = LoggerFactory.getLogger(NotebookReplyGuard.class);

  /** Tope de código de una respuesta. */
  private final CodeLengthGuard code = new CodeLengthGuard();
  /** Detector por instrucciones: son pocas (el catálogo del perfil las acota) y
   * armarlo tokeniza todo el prompt, así que no se rehace en cada respuesta. */
  private final Map<String, PromptLeakDetector> detectors = new ConcurrentHashMap<>();
  /** Métricas de los guardarraíles del cuaderno. */
  private final AgentMentionMetrics metrics;

  /** @param metricsParam métricas de los guardarraíles del cuaderno */
  NotebookReplyGuard(AgentMentionMetrics metricsParam) {
    this.metrics = metricsParam;
  }

  /** @param body respuesta sin etiquetas, ya acotada
   * @param systemPrompt instrucciones con las que se generó
   * @return lo que se puede publicar, o vacío si repetía las instrucciones */
  Optional<String> review(String body, String systemPrompt) {
    if (detectors.computeIfAbsent(systemPrompt, prompt -> new PromptLeakDetector(List.of(prompt))).leaks(body)) {
      metrics.recordNotebookGuardrail(NotebookGuardrail.OUTPUT_PROMPT_LEAK);
      LOG.warn("Cuaderno: la respuesta repetía las instrucciones del sistema y se reemplazó.");
      return Optional.empty();
    }
    if (code.exceeds(body)) {
      metrics.recordNotebookGuardrail(NotebookGuardrail.OUTPUT_CODE_HIDDEN);
      LOG.info("Cuaderno: la respuesta traía más código que el permitido y se ocultó.");
      return Optional.of(code.hide(body, OutputAntiLeakGuard.HIDDEN_CODE_ES));
    }
    return Optional.of(body);
  }
}
