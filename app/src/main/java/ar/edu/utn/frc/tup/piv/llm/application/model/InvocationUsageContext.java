package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.util.UUID;

/** Metadata opcional, sin contenido de pedidos ni respuestas, para el AI Gateway.
 *
 * @param courseCohortId cohorte a la que se atribuye el consumo, si se conoce
 * @param attributedUserId usuario al que se atribuye el consumo, si se conoce
 * @param aiEnabled snapshot del modo IA del curso; {@code null} significa desconocido
 * @param actor identidad del llamador y correlación, si están disponibles
 */
@SuppressWarnings("PMD.CommentSize")
public record InvocationUsageContext(
    UUID courseCohortId,
    UUID attributedUserId,
    Boolean aiEnabled,
    CallerIdentity actor) {

  /** Contexto reutilizable sin metadata de atribución. */
  private static final InvocationUsageContext EMPTY =
      new InvocationUsageContext(null, null, null, null);

  /** @return contexto explícitamente vacío para invocaciones legacy o administrativas */
  public static InvocationUsageContext empty() {
    return EMPTY;
  }
}
