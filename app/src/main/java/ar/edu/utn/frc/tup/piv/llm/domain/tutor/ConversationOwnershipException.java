package ar.edu.utn.frc.tup.piv.llm.domain.tutor;

import java.util.UUID;

/** Se lanza cuando el solicitante no es el dueño ni docente asignado a la
 * conversación (H03), o cuando el pedido al tutor es de otro desafío o curso
 * que el de la conversación. El handler la mapea a 404 con cuerpo RFC 7807.
 * <p>El mensaje unificado evita vectores de enumeración de recursos. */
public class ConversationOwnershipException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** @param conversationId conversación pedida sin ser su dueño */
  public ConversationOwnershipException(UUID conversationId) {
    super("Conversación no encontrada: " + conversationId);
  }
}
