package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.SummaryPlanJson;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.SummaryPlan;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** El plan que el modelo agrega al final de un resumen (SDD 22, F13): un bloque
 * {@code plan} con JSON, entre las etiquetas de apertura y cierre. Se saca del
 * texto antes de publicarlo y se valida aparte; si no viene o no es válido, el
 * plan sale de los subtítulos del resumen. El texto que se publica nunca lleva
 * el bloque, ni siquiera uno sin cerrar. */
final class SummaryPlanReply {
  /** Bloque completo, con o sin un cerco de código adentro. */
  private static final Pattern PLAN_BLOCK = Pattern.compile("<\\s*plan\\s*>(.*?)<\\s*/\\s*plan\\s*>",
      Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
  /** Un bloque que se abrió y no se cerró (la respuesta se cortó). */
  private static final Pattern UNCLOSED = Pattern.compile("<\\s*plan\\s*>.*\\z",
      Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
  /** Cerco de código que a veces rodea el JSON. */
  private static final Pattern FENCE = Pattern.compile("^```[a-zA-Z]*\\s*|\\s*```$");

  private SummaryPlanReply() { }

  /** @param text respuesta sin el bloque
   * @param plan el plan que trajo, si era válido */
  record Split(String text, Optional<SummaryPlan> plan) { }

  /** @param reply texto del modelo, puede ser {@code null}
   * @return el texto sin el bloque y el plan que traía, si era válido */
  static Split split(String reply) {
    if (reply == null) {
      return new Split(null, Optional.empty());
    }
    Matcher matcher = PLAN_BLOCK.matcher(reply);
    Optional<SummaryPlan> plan = Optional.empty();
    while (matcher.find()) {
      if (plan.isEmpty()) {
        plan = SummaryPlanJson.read(FENCE.matcher(matcher.group(1).strip()).replaceAll(""));
      }
    }
    String text = UNCLOSED.matcher(PLAN_BLOCK.matcher(reply).replaceAll("")).replaceAll("").strip();
    return new Split(text, plan);
  }

  /** @param proposed plan que trajo el modelo, si era válido
   * @param summary texto publicado del resumen
   * @param previous plan de la versión anterior, si lo hay
   * @return el plan que se guarda: el del modelo, o el de los subtítulos, con
   *     ids estables */
  static Optional<SummaryPlan> resolve(Optional<SummaryPlan> proposed, String summary,
      Optional<SummaryPlan> previous) {
    return proposed.or(() -> SummaryPlan.fromHeadings(summary)).map(plan -> plan.withStableIds(previous));
  }

  /** @param previous plan de la versión anterior, si lo hay
   * @return el bloque con ese plan para el prompt, o vacío */
  static String block(Optional<SummaryPlan> previous) {
    return previous.map(plan -> "<plan_del_resumen>\n" + AgentPromptBuilder.untrusted(SummaryPlanJson.write(plan))
        + "\n</plan_del_resumen>\n\n").orElse("");
  }
}
