package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.turn;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Marca de la política de casos (decisión 13) dentro de {@code draft_meta}:
 * las sesiones nuevas la llevan con la política v2; las anteriores no.
 */
public final class CopilotCasesPolicy {

  /** Clave de la marca de política dentro de {@code draft_meta}. */
  public static final String CASES_POLICY = "cases_policy";
  /** Valor de la política nueva: seis casos mínimos con cobertura por nivel. */
  public static final int CASES_POLICY_V2 = 2;

  private CopilotCasesPolicy() {
  }

  /** @param draftMeta {@code draft_meta} de la sesión
   * @return si la sesión aplica la política nueva de casos */
  public static boolean newCasesPolicy(JsonNode draftMeta) {
    return draftMeta.path(CASES_POLICY).asInt() >= CASES_POLICY_V2;
  }

  /** Conserva la marca de política de la sesión anterior en un draft_meta nuevo.
   * @param out {@code draft_meta} que se arma
   * @param previous {@code draft_meta} anterior; puede ser nulo
   * @return el mismo {@code out} */
  public static ObjectNode keepCasesPolicy(ObjectNode out, JsonNode previous) {
    if (previous != null && previous.has(CASES_POLICY)) {
      out.set(CASES_POLICY, previous.get(CASES_POLICY));
    }
    return out;
  }
}
