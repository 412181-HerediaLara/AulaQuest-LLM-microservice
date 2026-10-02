package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

/** Mensaje de contexto que acompaña al candidato (EP-08): -2 y -1 son los
 * anteriores; +1 es opcional y solo existe en la re-moderación.
 * @param position posición relativa al candidato (-2, -1 o +1)
 * @param senderId id seudónimo del emisor
 * @param text texto del mensaje de contexto */
public record ContextMessage(int position, String senderId, String text) {

  /** Normaliza nulos a cadena vacía. */
  public ContextMessage {
    if (text == null) {
      text = "";
    }
    if (senderId == null) {
      senderId = "";
    }
  }
}
