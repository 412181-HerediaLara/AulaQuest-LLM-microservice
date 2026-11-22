package ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Árbitro del equipo: solo interviene donde A y B difieren de nivel y solo
 * decide citando una regla vigente, o declara duda. Nunca promedia. Valida
 * la propuesta del modelo contra las reglas recibidas: regla inexistente,
 * sin reglas o sin propuesta termina en duda. */
public final class EvaluationArbiter {
  private EvaluationArbiter() { }

  /** @param evaluationA evaluación de A
   * @param evaluationB evaluación de B, sobre las mismas dimensiones
   * @param rules reglas vigentes de la rúbrica y de las skills
   * @return las dimensiones con desacuerdo de nivel; vacío si coinciden
   * @throws IllegalArgumentException si no evaluaron las mismas dimensiones */
  public static List<Disagreement> disagreements(
      TeamEvaluation evaluationA, TeamEvaluation evaluationB, List<ArbiterRule> rules) {
    if (!evaluationA.dimensions().equals(evaluationB.dimensions())) {
      throw new IllegalArgumentException("A y B tienen que haber evaluado las mismas dimensiones");
    }
    List<Disagreement> found = new java.util.ArrayList<>();
    for (String key : evaluationA.dimensions()) {
      DimensionVerdict verdictA = evaluationA.verdicts().get(key);
      DimensionVerdict verdictB = evaluationB.verdicts().get(key);
      if (verdictA.level() != verdictB.level()) {
        found.add(new Disagreement(key, verdictA, verdictB,
            rules.stream().filter(rule -> rule.appliesTo(key)).toList()));
      }
    }
    return List.copyOf(found);
  }

  /** @param disagreements dimensiones con desacuerdo, de {@link #disagreements}
   * @return si hay que llamar al modelo del árbitro: alguna dimensión en
   *     desacuerdo tiene reglas para citar; sin reglas la respuesta ya es duda */
  public static boolean needsModel(List<Disagreement> disagreements) {
    return disagreements.stream().anyMatch(Disagreement::hasRules);
  }

  /** @param disagreements dimensiones con desacuerdo, de {@link #disagreements}
   * @param proposals decisión propuesta por el modelo por dimensión; puede
   *     faltar alguna
   * @return una decisión por cada dimensión con desacuerdo
   */
  public static ArbitrationResult decide(
      List<Disagreement> disagreements, Map<String, ArbiterDecision> proposals) {
    Map<String, ArbiterDecision> decisions = new LinkedHashMap<>();
    for (Disagreement disagreement : disagreements) {
      decisions.put(disagreement.dimension(),
          decide(disagreement, proposals.get(disagreement.dimension())));
    }
    return new ArbitrationResult(decisions);
  }

  private static ArbiterDecision decide(Disagreement disagreement, ArbiterDecision proposal) {
    if (!disagreement.hasRules()) {
      return new ArbiterDecision.Doubt("No hay una regla vigente para resolver el desacuerdo en "
          + disagreement.dimension());
    }
    if (proposal == null) {
      return new ArbiterDecision.Doubt("El árbitro no resolvió el desacuerdo en " + disagreement.dimension());
    }
    return switch (proposal) {
      case ArbiterDecision.Doubt doubt -> doubt;
      case ArbiterDecision.Chosen chosen -> disagreement.rules().stream()
          .anyMatch(rule -> rule.id().equals(chosen.ruleId()))
          ? chosen
          : new ArbiterDecision.Doubt("La regla citada '" + chosen.ruleId()
              + "' no existe entre las vigentes para " + disagreement.dimension());
    };
  }
}
