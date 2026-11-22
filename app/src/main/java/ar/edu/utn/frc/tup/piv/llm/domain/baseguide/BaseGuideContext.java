package ar.edu.utn.frc.tup.piv.llm.domain.baseguide;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.UntrustedText;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.ArbiterRule;
import java.util.List;
import java.util.Objects;

/** La guía base tal como la ven A, B y el árbitro, y la versión que la identifica.
 * Va siempre al principio de las secciones de instrucciones: el piso manda sobre
 * todo lo demás.
 * @param number número de versión
 * @param hash hash del texto, que viaja con el perfil de la corrida
 * @param text texto completo de la guía; vacío si no hay guía */
public record BaseGuideContext(int number, String hash, String text) {
  /** Sin guía: los prompts quedan como antes. */
  public static final BaseGuideContext NONE = new BaseGuideContext(0, "", "");
  /** Encabezado de la sección en el prompt. */
  static final String HEADING = "\nGUÍA BASE DEL EVALUADOR (rige para todo el equipo; las reglas con id se pueden citar):\n";
  /** Orden de prioridad que el prompt fija sin depender del texto editable. */
  static final String PRIORITY = "Orden de prioridad cuando dos reglas chocan: piso → reglas aprobadas del docente"
      + " → skills del docente → criterio por defecto.\n";

  /** Exige texto y hash: sin guía se usa NONE. */
  public BaseGuideContext {
    Objects.requireNonNull(text, "text");
    Objects.requireNonNull(hash, "hash");
  }

  /** @return si hay guía que mostrar */
  public boolean present() {
    return !BaseGuideHash.normalize(text).isEmpty();
  }

  /** @return la sección del prompt, o vacío si no hay guía */
  public String section() {
    return present() ? HEADING + PRIORITY + UntrustedText.neutralize(BaseGuideHash.normalize(text)) + "\n" : "";
  }

  /**
   * @return las reglas con id (P1…P5, A1…A6) que el árbitro puede citar,
   *     aplicables a todas las dimensiones
   */
  public List<ArbiterRule> arbiterRules() {
    return BaseGuideRules.of(text).stream().map(rule -> new ArbiterRule(rule.id(), null, rule.text())).toList();
  }
}
