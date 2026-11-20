package ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Los ids que A y B pueden citar en {@code rules}: los de las reglas de la
 * corrida (guía base, reglas del docente, skills) y los de las pautas
 * numeradas dentro de las skills ({@code D1.}, {@code D2.}…), que se citan
 * sueltas aunque la regla del árbitro sea la skill entera. Las pautas pueden
 * llegar también en el perfil efectivo (un JSON con el salto de línea
 * escapado como {@code \n}), así que se buscan ahí. */
public final class CitableRuleIds {
  /** Una pauta numerada al inicio de línea: {@code D3.} o {@code **A1.}. */
  private static final Pattern NUMBERED =
      Pattern.compile("(?m)(?:^|\\\\n)\\s*(?:[-*]\\s*)?(?:\\*\\*)?([A-Z]{1,2}\\d{1,3})\\.");

  private CitableRuleIds() { }

  /** @param rules reglas de la corrida
   * @return sus ids y los de las pautas numeradas de sus textos, sin repetir */
  public static Set<String> of(List<ArbiterRule> rules) {
    return of(rules, null);
  }

  /** @param rules reglas de la corrida
   * @param effectiveProfile perfil efectivo compilado de la corrida (JSON con las
   *     skills del docente), o nulo
   * @return los ids de las reglas, los de las pautas numeradas de sus textos y los
   *     del perfil efectivo, sin repetir */
  public static Set<String> of(List<ArbiterRule> rules, String effectiveProfile) {
    Set<String> ids = new LinkedHashSet<>();
    for (ArbiterRule rule : rules) {
      ids.add(rule.id());
      addNumbered(ids, rule.text());
    }
    addNumbered(ids, effectiveProfile);
    return ids;
  }

  private static void addNumbered(Set<String> ids, String text) {
    if (text == null) {
      return;
    }
    Matcher found = NUMBERED.matcher(text);
    while (found.find()) {
      ids.add(found.group(1));
    }
  }
}
