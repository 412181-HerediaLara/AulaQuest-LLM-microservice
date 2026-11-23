package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentChatPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookRuntime;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSummary;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Resúmenes en el chat del cuaderno (SDD 19, F10): tienen su propio largo,
 * llevan citas y el alumno los puede mejorar en el turno siguiente. Para eso
 * el agente lee entero el último resumen (el historial recorta cada mensaje)
 * y la búsqueda suma su título al pedido del alumno. Fuera del cuaderno un
 * resumen se trata como una respuesta con el material. */
final class NotebookSummaries {
  /** Largo que se le pide al modelo; el código igual controla el tope. */
  static final int REQUESTED_MAX_CHARS = 3500;

  private NotebookSummaries() { }

  /** @param kind tipo que eligió el modelo
   * @param notebook si responde como el cuaderno del alumno
   * @return el tipo que se guarda: un resumen solo existe en el cuaderno */
  static AgentReply.Kind kind(AgentReply.Kind kind, boolean notebook) {
    return kind == AgentReply.Kind.SUMMARY && !notebook ? AgentReply.Kind.MATERIAL : kind;
  }

  /** @param kind tipo de la respuesta
   * @param notebook si responde como el cuaderno del alumno
   * @param runtime cuaderno desplegado, o {@code null}
   * @return cuánto puede ocupar la respuesta */
  static int budget(AgentReply.Kind kind, boolean notebook, NotebookRuntime runtime) {
    return kind == AgentReply.Kind.SUMMARY && runtime != null ? runtime.summaryMaxChars()
        : AgentReply.bodyBudget(kind, AgentMentionLimits.CHAT_ANSWER_MAX_CHARS, notebook);
  }

  // Un resumen que cita material que el alumno ya no ve no se reutiliza, igual
  // que el historial: no se lo vuelve a mostrar al modelo.
  /** @param recent últimos mensajes de la conversación, del más viejo al más nuevo
   * @param visible documentos y fuentes propias que el alumno puede ver
   * @return el texto del resumen si la última respuesta del agente fue uno y
   *     solo cita material visible */
  static Optional<String> previous(List<AgentChatPort.Message> recent, Set<UUID> visible) {
    return previousMessage(recent, visible).map(AgentChatPort.Message::content);
  }

  /** @param recent últimos mensajes de la conversación, del más viejo al más
   *     nuevo
   * @param visible documentos y fuentes propias que el alumno puede ver
   * @return el mensaje del resumen si la última respuesta del agente fue uno y
   *     solo cita material visible; su id trae el plan de esa versión (SDD 22)
   */
  static Optional<AgentChatPort.Message> previousMessage(List<AgentChatPort.Message> recent, Set<UUID> visible) {
    for (int index = recent.size() - 1; index >= 0; index--) {
      AgentChatPort.Message message = recent.get(index);
      if (AgentChatPort.AGENT.equals(message.role())) {
        boolean usable = NotebookSummary.isSummary(message.kind())
            && message.citations().stream().allMatch(citation -> visible.contains(citation.documentId()));
        return usable ? Optional.of(message) : Optional.empty();
      }
    }
    return Optional.empty();
  }

  /** @param previous último resumen, si lo hay
   * @param text pedido del alumno
   * @return lo que se busca en las fuentes */
  static String searchText(Optional<String> previous, String text) {
    return previous.map(summary -> NotebookSummary.title(summary) + "\n" + text).orElse(text);
  }

  /** @param previous último resumen, si lo hay
   * @return el bloque con ese resumen para el prompt, o vacío */
  static String block(Optional<String> previous) {
    return previous.map(summary -> "<resumen_anterior>\n" + AgentPromptBuilder.untrusted(summary).strip()
        + "\n</resumen_anterior>\n\n").orElse("");
  }
}
