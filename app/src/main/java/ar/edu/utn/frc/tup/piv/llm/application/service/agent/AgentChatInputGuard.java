package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagQueryGuardrail;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentMentionMetrics.NotebookGuardrail;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InputGuard;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Guardarraíl de entrada del chat del agente: corta una pregunta
 * sospechosa antes de gastar cuota o llamar al modelo. El cuaderno aplica
 * la capa completa del tutor (SDD 19, F8); la burbuja, la de siempre. */
final class AgentChatInputGuard {
  /** Registro de diagnóstico; nunca incluye el texto del alumno. */
  private static final Logger LOG = LoggerFactory.getLogger(AgentChatInputGuard.class);

  /** Detectores de manipulación del tutor. */
  private final InputGuard inputGuard = new InputGuard();
  /** Validación de la pregunta antes del RAG, o {@code null}. */
  private final RagQueryGuardrail guardrail;
  /** Métricas de los guardarraíles del cuaderno. */
  private final AgentMentionMetrics metrics;

  /** @param guardrailParam validación de la pregunta antes del RAG, o {@code null}
   * @param metricsParam métricas de los guardarraíles del cuaderno */
  AgentChatInputGuard(RagQueryGuardrail guardrailParam, AgentMentionMetrics metricsParam) {
    this.guardrail = guardrailParam;
    this.metrics = metricsParam;
  }

  // El cuaderno suma delimitadores de rol falsos y contenido codificado.
  /** @param text pregunta del alumno
   * @param sessionKey clave del alumno para el cooldown
   * @param notebook si la pregunta viene del cuaderno */
  void check(String text, String sessionKey, boolean notebook) {
    if (notebook ? inputGuard.isSuspicious(text) : inputGuard.isJailbreak(text)) {
      if (notebook) {
        metrics.recordNotebookGuardrail(NotebookGuardrail.INPUT_SUSPICIOUS);
      }
      LOG.warn("Intento de manipulación en el chat del agente: se corta antes del RAG.");
      throw new CodedException(CatalogCodes.LLM_AGENT_GUARDRAIL_BLOCKED, "Intento de manipulación bloqueado");
    }
    if (guardrail != null) {
      var result = guardrail.validate(text, sessionKey);
      if (!result.valid()) {
        throw new CodedException(CatalogCodes.LLM_AGENT_GUARDRAIL_BLOCKED, result.userMessage());
      }
    }
  }
}
