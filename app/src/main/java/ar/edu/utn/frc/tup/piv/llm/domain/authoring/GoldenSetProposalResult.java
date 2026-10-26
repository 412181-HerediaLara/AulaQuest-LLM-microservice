package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

import java.util.List;

/** Casos propuestos con sus notas sugeridas. Nada entra al golden set
 * oficial hasta que el docente los carga con el flujo de siempre.
 * @param challengeStatement enunciado del desafío usado
 * @param externalChallengeId identificador del desafío, o {@code null}
 * @param cases casos propuestos, en orden
 * @param provenance versión de la plantilla y modelo que los generó */
public record GoldenSetProposalResult(String challengeStatement, String externalChallengeId,
    List<ProposedGoldenCase> cases, Provenance provenance) {

  /** Copia inmutable de los casos. */
  public GoldenSetProposalResult {
    cases = List.copyOf(cases);
  }

  /** @param generatorVersion versión de la plantilla
   * @param modelId modelo que los generó */
  public record Provenance(String generatorVersion, String modelId) { }
}
