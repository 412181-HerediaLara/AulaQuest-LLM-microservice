package ar.edu.utn.frc.tup.piv.llm.moderation.domain.port;

import java.util.List;

/** Qué proveedores de moderación hay y cuáles deciden (MOD-H10b). Solo los que
 * dicen con qué responden ({@link ModerationClassifierPort#config}) entran:
 * son los que se pueden guardar y examinar. */
public interface ModerationProvidersPort {

  /** @return los proveedores habilitados cuyas respuestas se guardan, en el
   *     orden del ruteo */
  List<ModerationClassifierPort> cacheable();

  /** Con ruteo PRIORITY decide solo el primero; omni entra únicamente si el
   * primero falla, y eso no se reproduce desde lo guardado. Con ROUND_ROBIN
   * deciden todos.
   * @return los ids de los proveedores que deciden */
  List<String> deciding();
}
