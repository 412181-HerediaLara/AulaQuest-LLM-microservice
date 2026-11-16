package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentChatPort;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** Historial visible del chat del agente: un turno que cita material que el
 * alumno ya no puede ver no se le muestra. */
final class AgentChatHistory {

  private AgentChatHistory() { }

  /** @param chats historial guardado
   * @param owner cohorte y alumno
   * @param conversationId conversación, o {@code null} la de por defecto
   * @param limit tope de mensajes
   * @return los últimos mensajes de esa conversación */
  static List<AgentChatPort.Message> recent(AgentChatPort chats, Owner owner,
      UUID conversationId, int limit) {
    return conversationId == null
        ? chats.recent(owner.courseCohortId(), owner.learnerId(), limit)
        : chats.recent(owner.courseCohortId(), owner.learnerId(), conversationId, limit);
  }

  /** @param chats historial guardado
   * @param owner cohorte y alumno
   * @param conversationId conversación, o {@code null} la de por defecto
   * @param turn turno a guardar
   * @return el turno guardado */
  static AgentChatPort.Turn save(AgentChatPort chats, Owner owner,
      UUID conversationId, AgentChatPort.NewTurn turn) {
    return conversationId == null
        ? chats.save(owner.courseCohortId(), owner.learnerId(), turn)
        : chats.save(owner.courseCohortId(), owner.learnerId(), conversationId, turn);
  }

  /** @param courseCohortId cohorte
   * @param learnerId alumno */
  record Owner(UUID courseCohortId, UUID learnerId) { }

  /** @param messages turnos guardados
   * @param documents documentos y fuentes propias visibles
   * @return los turnos que no citan material oculto */
  static List<AgentChatPort.Message> visible(List<AgentChatPort.Message> messages,
      Set<UUID> documents) {
    Set<UUID> hidden = messages.stream()
        .filter(message -> message.citations().stream()
            .anyMatch(citation -> !documents.contains(citation.documentId())))
        .map(AgentChatPort.Message::requestKey).collect(Collectors.toSet());
    return messages.stream().filter(message -> !hidden.contains(message.requestKey())).toList();
  }

  /** @param messages turnos guardados
   * @param documents documentos y fuentes propias visibles
   * @return los turnos visibles como mensajes previos del prompt */
  static List<MentionContext.PriorMessage> prior(List<AgentChatPort.Message> messages,
      Set<UUID> documents) {
    return visible(messages, documents).stream()
        .map(message -> new MentionContext.PriorMessage(message.role(), message.content()))
        .toList();
  }
}
