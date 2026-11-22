package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.GoldenSetVerificationCasesPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GoldenSetVerificationCasesPort.Existing;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GoldenSetVerificationCasesPort.RubricDimension;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleViolation;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.GoldenSetLevelCoverage;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetDetail;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Exige la cobertura de niveles por criterio (decisión 13) en las altas
 * manuales, en la publicación de un golden set en borrador que está preparado
 * para una rúbrica y al calibrar. Los sets sin rúbrica no se miden: no hay
 * anclas contra las que hacerlo. */
@Component
public final class GoldenSetCoverageGate {
  /** Lectura de casos y anclas de la rúbrica. */
  private final GoldenSetVerificationCasesPort goldenSets;

  /** @param goldenSetsParam casos del borrador y anclas de la rúbrica */
  @Autowired
  public GoldenSetCoverageGate(GoldenSetVerificationCasesPort goldenSetsParam) {
    this.goldenSets = goldenSetsParam;
  }

  /** Rechaza si el borrador, con el caso nuevo si lo hay, deja un criterio sin
   * dos casos por nivel. Fuera de borrador no hace nada.
   * @param versionId versión de golden set
   * @param rubricVersionId rúbrica del set, o nulo
   * @param added nota del caso nuevo, o nulo si publica
   * @throws GoldenSetCoverageException si falta cobertura */
  public void require(UUID versionId, UUID rubricVersionId, Map<String, Integer> added) {
    if (rubricVersionId == null) {
      return;
    }
    Optional<List<Existing>> existing = goldenSets.existingIfDraft(versionId);
    if (existing.isEmpty()) {
      return;
    }
    List<Map<String, Integer>> scores = scoresOfCases(existing.get());
    if (added != null) {
      scores.add(added);
    }
    enforce(scores, anchorsOf(rubricVersionId));
  }

  /** Antes de calibrar: mide el set esté como esté (borrador o publicado),
   * porque la calibración lo usa tal cual.
   * @param goldenSetVersionId versión de golden set de la calibración
   * @param rubricVersionId rúbrica de la calibración
   * @throws GoldenSetCoverageException si falta cobertura con 6 o más casos */
  public void requireForCalibration(UUID goldenSetVersionId, UUID rubricVersionId) {
    enforce(scoresOfCases(goldenSets.cases(goldenSetVersionId)), anchorsOf(rubricVersionId));
  }

  /** Cobertura de un detalle leído frente a su rúbrica preparada.
   * @param detail versión con sus casos
   * @return estado y criterios; UNKNOWN si no tiene rúbrica */
  public GoldenSetLevelCoverage.Report report(GoldenSetDetail detail) {
    List<Map<String, Integer>> scores = new ArrayList<>();
    if (detail.cases() != null) {
      for (GoldenSetDetail.CaseItem item : detail.cases()) {
        Map<String, Integer> row = item.referenceScores() == null
            ? Map.of()
            : scoresOf(item.referenceScores());
        scores.add(row);
      }
    }
    UUID rubricVersionId = detail.preparedForRubricVersionId();
    return GoldenSetLevelCoverage.report(scores.size(), scores,
        rubricVersionId == null ? null : anchorsOf(rubricVersionId));
  }

  /** @param node referenceScores del caso: dimensión a nota
   * @return las notas por clave, en el orden del nodo */
  public static Map<String, Integer> scoresOf(JsonNode node) {
    Map<String, Integer> scores = new LinkedHashMap<>();
    node.fields().forEachRemaining(field -> scores.put(field.getKey(), field.getValue().asInt()));
    return scores;
  }

  private static List<Map<String, Integer>> scoresOfCases(List<Existing> existing) {
    return new ArrayList<>(existing.stream().map(Existing::scores).toList());
  }

  private static void enforce(List<Map<String, Integer>> scores, Map<String, List<Integer>> anchors) {
    List<BundleViolation> errors = GoldenSetLevelCoverage.issues(scores.size(), scores, anchors).stream()
        .filter(issue -> !GoldenSetLevelCoverage.isWarning(issue))
        .toList();
    if (!errors.isEmpty()) {
      throw new GoldenSetCoverageException(errors);
    }
  }

  private Map<String, List<Integer>> anchorsOf(UUID rubricVersionId) {
    Map<String, List<Integer>> anchors = new LinkedHashMap<>();
    for (RubricDimension dimension : goldenSets.dimensions(rubricVersionId)) {
      anchors.put(dimension.key(), dimension.anchors());
    }
    return anchors;
  }
}
