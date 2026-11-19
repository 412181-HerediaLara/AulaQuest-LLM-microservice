package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.goldenset;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.GoldenSetLevelCoverage;
import java.util.List;
import java.util.Map;

/** Cobertura de niveles (decisión 13) del detalle del golden set.
 * @param status COMPLETE, INCOMPLETE, MISSING o UNKNOWN (sin rúbrica asociada)
 * @param criteria criterios incompletos, con los casos que faltan por nivel */
public record LevelCoverageResponse(String status, List<CriterionCoverageResponse> criteria) {

  /** @param source cobertura de dominio
   * @return el DTO de frontera equivalente */
  public static LevelCoverageResponse from(GoldenSetLevelCoverage.Report source) {
    return new LevelCoverageResponse(source.status().name(),
        source.criteria().stream()
            .map(item -> new CriterionCoverageResponse(item.criterion(), item.missing()))
            .toList());
  }

  /** @param criterion clave del criterio
   * @param missing casos que faltan por nivel: LOW, MEDIUM y HIGH */
  public record CriterionCoverageResponse(String criterion, Map<String, Integer> missing) { }
}
