package ar.edu.utn.frc.tup.piv.llm.domain.tutor;

import java.time.OffsetDateTime;
import java.util.UUID;

/** Un turno de una {@link Conversation}. Portado.
 * @param id identificador del mensaje
 * @param conversationId conversación a la que pertenece el mensaje
 * @param rol emisor del turno ({@link #ROL_ALUMNO} o {@link #ROL_TUTOR})
 * @param contenido texto del mensaje
 * @param timestamp momento en que se emitió el mensaje */
public record Message(
    UUID id, UUID conversationId, String rol, String contenido, OffsetDateTime timestamp) {

  /** Valor de {@link #rol} para un turno emitido por el alumno. */
  public static final String ROL_ALUMNO = "alumno";
  /** Valor de {@link #rol} para un turno emitido por el tutor. */
  public static final String ROL_TUTOR = "tutor";

  /** @param conversationId conversación a la que pertenece el mensaje
   * @param rol emisor del turno
   * @param contenido texto del mensaje
   * @return un mensaje nuevo, con id generado y timestamp actual */
  public static Message de(UUID conversationId, String rol, String contenido) {
    return new Message(UUID.randomUUID(), conversationId, rol, contenido, OffsetDateTime.now());
  }
}
