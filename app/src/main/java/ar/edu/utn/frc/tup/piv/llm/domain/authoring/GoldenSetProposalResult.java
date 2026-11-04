package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

import java.util.List;
import java.util.UUID;

/** Casos propuestos con notas sugeridas; nada entra al golden set oficial.
 * @param challengeStatement enunciado del desafío usado
 * @param externalChallengeId identificador del desafío, o {@code null}
 * @param cases casos propuestos, en orden
 * @param provenance versión de la plantilla y modelo que los generó
 * @param rubricVersionId rúbrica de origen, o {@code null} */
public record GoldenSetProposalResult(String challengeStatement, String externalChallengeId,
    List<ProposedGoldenCase> cases, Provenance provenance, UUID rubricVersionId) {

  /** Sin rúbrica de origen.
   * @param challengeStatementParam enunciado
   * @param externalChallengeIdParam desafío
   * @param casesParam casos
   * @param provenanceParam procedencia */
  public GoldenSetProposalResult(String challengeStatementParam, String externalChallengeIdParam,
      List<ProposedGoldenCase> casesParam, Provenance provenanceParam) {
    this(challengeStatementParam, externalChallengeIdParam, casesParam, provenanceParam, null);
  }

  /** Copia inmutable de los casos. */
  public GoldenSetProposalResult {
    cases = List.copyOf(cases);
  }

  /** @param generatorVersion versión de la plantilla
   * @param modelId modelo que los generó */
  public record Provenance(String generatorVersion, String modelId) { }
}
