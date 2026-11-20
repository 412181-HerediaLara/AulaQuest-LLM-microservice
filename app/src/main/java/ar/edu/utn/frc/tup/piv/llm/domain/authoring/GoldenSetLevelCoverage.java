package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationLevels;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Cobertura de niveles por criterio de un golden set (decisión 13). La nota
 * de cada criterio se compara con las anclas de ese mismo criterio. Desde
 * {@value #ENFORCED_FROM} casos cada criterio necesita al menos
 * {@value #REQUIRED_PER_LEVEL} casos en cada nivel. Con 3 a 5 casos no se
 * rechaza: sale un aviso. */
public final class GoldenSetLevelCoverage {
  /** Código de la violación cuando falta un nivel (error). */
  public static final String CODE = "LEVELS_MISSING";
  /** Código del aviso cuando el set tiene 3 a 5 casos y le faltan niveles. */
  public static final String INCOMPLETE = "LEVELS_INCOMPLETE";
  /** Casos que se admiten sin exigir cobertura. */
  public static final int FREE_CASES = 5;
  /** Desde esta cantidad de casos la cobertura es obligatoria. */
  public static final int ENFORCED_FROM = FREE_CASES + 1;
  /** Desde esta cantidad de casos se avisa si falta cobertura. */
  public static final int WARNED_FROM = 3;
  /** Casos requeridos por nivel y por criterio. */
  public static final int REQUIRED_PER_LEVEL = 2;
  /** Nombres de los niveles, del más bajo al más alto. */
  private static final List<String> NAMES = List.of("LOW", "MEDIUM", "HIGH");
  /** Nombres de los niveles para el docente, en el mismo orden. */
  private static final List<String> LEVEL_WORDS = List.of("bajo", "medio", "alto");
  /** Ruta del golden set en los errores y avisos. */
  private static final String PATH = "/golden_cases";

  private GoldenSetLevelCoverage() { }

  /** @param criterion clave del criterio
   * @param missing casos que faltan por nivel: LOW, MEDIUM y HIGH */
  public record CriterionMissing(String criterion, Map<String, Integer> missing) { }

  /** @param cases cantidad de casos del set
   * @return si hay que exigir la cobertura */
  public static boolean enforced(int cases) {
    return cases >= ENFORCED_FROM;
  }

  /** @param cases cantidad de casos del set
   * @return si corresponde el aviso de cobertura incompleta */
  public static boolean warned(int cases) {
    return cases >= WARNED_FROM && cases <= FREE_CASES;
  }

  /** @param scores notas por criterio de cada caso
   * @param anchors anclas de cada criterio
   * @return faltantes por criterio y nivel, solo de los criterios incompletos */
  public static List<CriterionMissing> missingByCriterion(
      List<Map<String, Integer>> scores, Map<String, List<Integer>> anchors) {
    List<CriterionMissing> result = new ArrayList<>();
    anchors.forEach((key, scale) -> {
      if (scale.size() == NAMES.size()) {
        Map<String, Integer> missing = missingLevels(key, scale, scores);
        if (missing.values().stream().anyMatch(count -> count > 0)) {
          result.add(new CriterionMissing(key, Map.copyOf(missing)));
        }
      }
    });
    return List.copyOf(result);
  }

  /** @param key clave del criterio
   * @param scale anclas del criterio, ascendentes
   * @param scores notas por criterio de cada caso
   * @return casos que faltan por nivel: LOW, MEDIUM y HIGH */
  private static Map<String, Integer> missingLevels(String key, List<Integer> scale,
      List<Map<String, Integer>> scores) {
    int[] counts = new int[NAMES.size()];
    List<Integer> sorted = scale.stream().sorted().toList();
    for (Map<String, Integer> item : scores) {
      Integer score = item.get(key);
      if (score != null) {
        counts[CalibrationLevels.levelOf(score, sorted)]++;
      }
    }
    Map<String, Integer> missing = new LinkedHashMap<>();
    for (int level = 0; level < NAMES.size(); level++) {
      missing.put(NAMES.get(level), Math.max(0, REQUIRED_PER_LEVEL - counts[level]));
    }
    return missing;
  }

  /** Errores y avisos de cobertura, uno por criterio incompleto: con 6 o más
   * casos son {@link #CODE}, con 3 a 5 {@link #INCOMPLETE}.
   * @param cases cantidad de casos del set
   * @param scores notas por criterio de cada caso
   * @param anchors anclas de cada criterio
   * @return los problemas con el formato del bundle */
  public static List<BundleViolation> issues(int cases, List<Map<String, Integer>> scores,
      Map<String, List<Integer>> anchors) {
    if (!enforced(cases) && !warned(cases)) {
      return List.of();
    }
    String code = enforced(cases) ? CODE : INCOMPLETE;
    return missingByCriterion(scores, anchors).stream()
        .map(missing -> new BundleViolation(PATH, code,
            message(missing),
            Map.of("criterion", missing.criterion(), "missing", missing.missing())))
        .toList();
  }

  // Texto para el docente: criterio, casos que faltan por nivel y la regla.
  private static String message(CriterionMissing missing) {
    List<String> parts = new ArrayList<>();
    for (int level = 0; level < NAMES.size(); level++) {
      int count = missing.missing().getOrDefault(NAMES.get(level), 0);
      if (count > 0) {
        parts.add(count + " de nivel " + LEVEL_WORDS.get(level));
      }
    }
    return "Al criterio " + missing.criterion() + " le faltan casos: " + String.join(", ", parts)
        + ". Cada criterio necesita al menos " + REQUIRED_PER_LEVEL
        + " casos de nivel bajo, " + REQUIRED_PER_LEVEL + " de nivel medio y " + REQUIRED_PER_LEVEL
        + " de nivel alto; cada nota cuenta en el nivel de la referencia más cercana";
  }

  /** Estado de la cobertura de un golden set frente a su rúbrica. */
  public enum Status {
    /** Cada criterio tiene al menos dos casos por nivel. */
    COMPLETE,
    /** Faltan niveles y el set tiene tres o más casos. */
    INCOMPLETE,
    /** Faltan niveles y el set tiene menos de tres casos. */
    MISSING,
    /** El set no tiene rúbrica asociada: no hay anclas contra las que medir. */
    UNKNOWN
  }

  /** Cobertura de un golden set para una lectura.
   * @param status estado de la cobertura
   * @param criteria criterios incompletos y sus faltantes */
  public record Report(Status status, List<CriterionMissing> criteria) {
    /** Copia defensiva de los criterios. */
    public Report {
      criteria = List.copyOf(criteria);
    }
  }

  /** @param cases cantidad de casos del set
   * @param scores notas por criterio de cada caso
   * @param anchors anclas de cada criterio, o nulo si el set no tiene rúbrica
   * @return el estado de la cobertura y los criterios incompletos */
  public static Report report(int cases, List<Map<String, Integer>> scores,
      Map<String, List<Integer>> anchors) {
    if (anchors == null) {
      return new Report(Status.UNKNOWN, List.of());
    }
    List<CriterionMissing> gaps = missingByCriterion(scores, anchors);
    if (gaps.isEmpty()) {
      return new Report(Status.COMPLETE, List.of());
    }
    return new Report(cases < WARNED_FROM ? Status.MISSING : Status.INCOMPLETE, gaps);
  }

  /** @param issue un problema de cobertura
   * @return si es un aviso y no un error */
  public static boolean isWarning(BundleViolation issue) {
    return INCOMPLETE.equals(issue.code());
  }
}
