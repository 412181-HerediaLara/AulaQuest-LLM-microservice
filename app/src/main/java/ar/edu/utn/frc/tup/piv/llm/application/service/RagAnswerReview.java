package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InputGuard;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.CitationCheck;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.PromptLeakCheck;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Revisa la respuesta del modelo antes de entregarla (LLM-EP09-H04): se
 * descarta si reproduce el prompt de sistema (#3959) o cita fuentes que no se
 * recuperaron (#3958). También cuenta y registra las abstenciones (#3962). */
final class RagAnswerReview {
  /** Logger del chat RAG (sin texto del modelo ni prompts). */
  private static final Logger LOG = LoggerFactory.getLogger(RagChatService.class);

  /** Abstenciones por motivo. */
  private final RagMetrics metrics;

  /** @param metricsParam abstenciones por motivo */
  RagAnswerReview(RagMetrics metricsParam) {
    this.metrics = metricsParam;
  }

  /** @param text respuesta del modelo
   * @param systemPrompt prompt de sistema enviado al modelo
   * @param context fragmentos que se le dieron como contexto
   * @param request consulta, con la cohorte y la correlación para el log
   * @return el texto a entregar al alumno y su estado */
  Verdict review(
      String text, String systemPrompt, List<DocumentChunk> context, Consulta request) {
    if (PromptLeakCheck.leaks(text, systemPrompt)) {
      LOG.warn(
          "Respuesta RAG descartada por reproducir el prompt de sistema [courseCohortId={},"
              + " traceparent={}, requestId={}]",
          request.courseCohortId(),
          request.actor().traceparent(),
          request.actor().requestId());
      return new Verdict(InputGuard.SAFE_REDIRECT, RagChatService.ESTADO_FUGA_DE_PROMPT);
    }
    var invalid = CitationCheck.invalidCitations(text, context);
    if (invalid.isEmpty()) {
      return new Verdict(text, RagChatService.ESTADO_OK);
    }
    LOG.warn(
        "Respuesta RAG descartada por cita inválida [courseCohortId={}, citas={},"
            + " traceparent={}, requestId={}]",
        request.courseCohortId(),
        invalid,
        request.actor().traceparent(),
        request.actor().requestId());
    metrics.recordAbstention(RagMetrics.AbstentionReason.INVALID_CITATION);
    return new Verdict(RagChatService.MENSAJE_CITA_INVALIDA, RagChatService.ESTADO_CITA_INVALIDA);
  }

  /** Cuenta la abstención y la deja en el log con la cohorte (que no va como
   * etiqueta de la métrica) y la correlación de la consulta.
   * @param reason motivo de la abstención
   * @param request consulta, con la cohorte y la correlación para el log */
  void abstained(RagMetrics.AbstentionReason reason, Consulta request) {
    metrics.recordAbstention(reason);
    LOG.info(
        "Abstención del chat RAG [motivo={}, courseCohortId={}, traceparent={}, requestId={}]",
        reason,
        request.courseCohortId(),
        request.actor().traceparent(),
        request.actor().requestId());
  }

  /** Cohorte y correlación de la consulta que se revisa.
   * @param courseCohortId cohorte de la consulta
   * @param actor identidad y correlación (traceparent, X-Request-Id) */
  record Consulta(UUID courseCohortId, CallerIdentity actor) { }

  /** Resultado de la revisión.
   * @param texto texto a entregar al alumno
   * @param estado estado de la respuesta */
  record Verdict(String texto, String estado) { }
}
