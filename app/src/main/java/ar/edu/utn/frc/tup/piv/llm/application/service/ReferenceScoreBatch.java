package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationScoreCorrectionPort.CaseRef;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** Planifica un lote de corrección de notas: valida cada caso contra la corrida
 * original y arma los cambios y las diferencias de todo el lote. */
final class ReferenceScoreBatch {
  /** Procedencia de una nota corregida por el docente. */
  private static final String TEACHER = CalibrationScoreCorrectionService.TEACHER;

  private ReferenceScoreBatch() { }

  /** Valida el lote y junta los cambios por caso.
   * @param cases notas nuevas por caso
   * @param parentCases casos de la corrida original, por id
   * @param differences se completa con las diferencias de todo el lote
   * @return cambios por caso, en el orden del lote */
  static List<CalibrationScoreCorrectionService.CaseChange> plan(
      List<CalibrationScoreCorrectionService.CaseScores> cases, Map<UUID, CaseRef> parentCases,
      List<CalibrationScoreCorrectionService.ScoreDifference> differences) {
    if (cases == null || cases.isEmpty()) {
      throw CatalogCodes.invalid("Indicá al menos un caso para corregir");
    }
    Set<UUID> seen = new HashSet<>();
    List<CalibrationScoreCorrectionService.CaseChange> changes = new ArrayList<>();
    for (CalibrationScoreCorrectionService.CaseScores item : cases) {
      if (item.caseId() == null || !seen.add(item.caseId())) {
        throw CatalogCodes.invalid("Hay casos repetidos o sin identificar en la corrección");
      }
      CaseRef current = parentCases.get(item.caseId());
      if (current == null) {
        throw new ResourceNotFoundException("El caso no pertenece a la calibración");
      }
      if (item.referenceScores() == null
          || !item.referenceScores().keySet().equals(current.referenceScores().keySet())) {
        throw CatalogCodes.invalid("Cada caso debe traer todos sus criterios de nota");
      }
      differences.addAll(CalibrationScoreCorrectionService.differences(current, item.referenceScores()));
      changes.add(new CalibrationScoreCorrectionService.CaseChange(current.order(),
          item.referenceScores(), sourcesAfter(current, item.referenceScores())));
    }
    return changes;
  }

  // Lo que cambió pasa a TEACHER; lo demás conserva su procedencia.
  private static Map<String, String> sourcesAfter(CaseRef current, Map<String, Integer> proposed) {
    Map<String, String> sources = new LinkedHashMap<>(current.scoreSources());
    proposed.forEach((dimension, score) -> {
      if (!Objects.equals(current.referenceScores().get(dimension), score)) {
        sources.put(dimension, TEACHER);
      }
    });
    return sources;
  }
}
