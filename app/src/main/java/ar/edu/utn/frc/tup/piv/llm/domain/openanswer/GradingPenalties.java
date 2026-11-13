package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

// Penalizaciones de la pregunta (registro 2026-11-12): de 1 a 10 reglas con
// nombre, descripción y peso; los pesos suman como mucho 100 y cada uno es
// cuánto de la pregunta descuenta como máximo. Funcionan con la rúbrica de
// texto o con criterios. El modelo dice cuánto no se cumplió cada regla sin
// ver los pesos; el descuento y el neto los calcula esta clase, en decimal.
/** @param items penalizaciones en el orden en que las cargó el docente */
public record GradingPenalties(List<GradingPenalty> items) {

  /** Cantidad máxima de penalizaciones. */
  public static final int MAX_PENALTIES = 10;

  /** La misma regla de clave que los criterios. */
  private static final Pattern KEY = Pattern.compile("[\\p{Ll}\\p{Nd}_]{1,40}");

  /** Lo más que pueden sumar los pesos: el total de la pregunta. */
  private static final BigDecimal TOTAL_WEIGHT = BigDecimal.valueOf(100);

  /** Sufijo de la versión de prompt cuando hay penalizaciones. */
  public static final String PROMPT_VERSION_SUFFIX = "-p1";

  /** Copia las penalizaciones y exige las reglas propias (sin mirar criterios).
   * @throws IllegalArgumentException con el primer motivo que no se cumple */
  public GradingPenalties {
    List<String> problems = problems(items, List.of(), null);
    if (!problems.isEmpty()) {
      throw new IllegalArgumentException(problems.get(0));
    }
    items = List.copyOf(items);
  }

  /** Todos los motivos por los que las penalizaciones no son válidas, con su
   * ruta ({@code penalties[1].weight}); nunca repiten el texto recibido.
   * @param items penalizaciones tal como llegan
   * @param criteria criterios del pedido, o vacía; sus claves no se repiten
   * @param generalInstructions instrucción general del pedido, o null
   * @return los motivos; vacía si son válidas */
  public static List<String> problems(List<GradingPenalty> items, List<GradingCriterion> criteria,
      String generalInstructions) {
    List<String> problems = new ArrayList<>();
    if (items == null || items.isEmpty() || items.size() > MAX_PENALTIES) {
      problems.add("penalties necesita de 1 a " + MAX_PENALTIES + " penalizaciones");
      return problems;
    }
    Set<String> criteriaKeys = criteriaKeys(criteria);
    Set<String> keys = new HashSet<>();
    BigDecimal weights = BigDecimal.ZERO;
    int text = 0;
    for (int index = 0; index < items.size(); index++) {
      GradingPenalty item = items.get(index);
      String path = "penalties[" + index + "]";
      if (item == null) {
        problems.add(path + " es obligatorio");
        continue;
      }
      checkKey(item.key(), path, keys, criteriaKeys, problems);
      checkText(item.name(), path + ".name", GradingCriteria.MAX_NAME, problems);
      checkText(item.description(), path + ".description", GradingCriteria.MAX_DESCRIPTION, problems);
      weights = weights.add(checkWeight(item.weight(), path, problems));
      text += codePoints(item.name()) + codePoints(item.description());
    }
    if (problems.isEmpty() && weights.compareTo(TOTAL_WEIGHT) > 0) {
      problems.add("los pesos de penalties no pueden sumar más de 100");
    }
    // El tope es conjunto con los criterios y la instrucción general; si
    // ellos solos ya lo pasan, el motivo lo da GradingCriteria.
    int base = criteriaText(criteria, generalInstructions);
    if (base <= GradingCriteria.MAX_TOTAL_TEXT && base + text > GradingCriteria.MAX_TOTAL_TEXT) {
      problems.add("los nombres y descripciones de penalties junto con criteria y grading_instructions "
          + "superan los " + GradingCriteria.MAX_TOTAL_TEXT + " caracteres");
    }
    return problems;
  }

  // Aplica lo que respondió el modelo sobre la evaluación de la rúbrica: exige
  // una entrada por penalización, sin faltantes ni extras (si no,
  // IllegalArgumentException), descuenta peso/100 x breach del total de la
  // pregunta y nunca deja el neto debajo de 0.
  /** @param rubric evaluación de la rúbrica, antes de penalizar
   * @param breaches incumplimiento y justificación de cada una, por clave
   * @param threshold umbral del total redondeado para sugerir correcta
   * @return la evaluación con el neto, la rúbrica y cada descuento */
  public RubricEvaluation applyTo(RubricEvaluation rubric, Map<String, GradingCriteria.Scored> breaches,
      BigDecimal threshold) {
    GradingCriteria.requireThreshold(threshold);
    if (breaches == null || !breaches.keySet().equals(keys())) {
      throw new IllegalArgumentException("El modelo no evaluó exactamente las penalizaciones pedidas");
    }
    List<PenaltyScore> scores = new ArrayList<>();
    BigDecimal deducted = BigDecimal.ZERO;
    for (GradingPenalty item : items) {
      GradingCriteria.Scored one = breaches.get(item.key());
      BigDecimal deduction = item.weight().multiply(BigDecimal.valueOf(one.score())).movePointLeft(2);
      scores.add(new PenaltyScore(item.key(), item.name(), item.weight(), one.score(), deduction.doubleValue(),
          one.justification()));
      deducted = deducted.add(deduction);
    }
    BigDecimal rubricScore = BigDecimal.valueOf(rubric.score());
    BigDecimal net = rubricScore.subtract(deducted).max(BigDecimal.ZERO);
    return new RubricEvaluation(correct(rubric, net, deducted.signum() > 0, threshold), net.doubleValue(),
        rubric.justification(), rubric.model(), rubric.promptVersion() + PROMPT_VERSION_SUFFIX,
        rubric.criteria(), rubric.score(), scores);
  }

  // Con criterios la decisión sale del neto, como sin penalizaciones. Con la
  // rúbrica de texto la decide el modelo y el umbral no la rige; una
  // penalización solo puede apagarla si la hizo cruzar el umbral: la rúbrica
  // lo alcanzaba y el neto ya no. Debajo del umbral, el veredicto del modelo
  // queda (como sin penalizaciones).
  private static boolean correct(RubricEvaluation rubric, BigDecimal net, boolean deducted,
      BigDecimal threshold) {
    if (!rubric.criteria().isEmpty()) {
      return GradingCriteria.meets(net, threshold);
    }
    boolean crossed = deducted && GradingCriteria.meets(BigDecimal.valueOf(rubric.score()), threshold)
        && !GradingCriteria.meets(net, threshold);
    return rubric.correct() && !crossed;
  }

  private Set<String> keys() {
    Set<String> keys = new HashSet<>();
    items.forEach(item -> keys.add(item.key()));
    return keys;
  }

  private static Set<String> criteriaKeys(List<GradingCriterion> criteria) {
    Set<String> keys = new HashSet<>();
    if (criteria != null) {
      criteria.stream().filter(item -> item != null && item.key() != null).forEach(item -> keys.add(item.key()));
    }
    return keys;
  }

  private static int criteriaText(List<GradingCriterion> criteria, String generalInstructions) {
    int text = codePoints(generalInstructions);
    if (criteria != null) {
      for (GradingCriterion item : criteria) {
        if (item != null) {
          text += codePoints(item.name()) + codePoints(item.description());
        }
      }
    }
    return text;
  }

  private static void checkKey(String key, String path, Set<String> keys, Set<String> criteriaKeys,
      List<String> problems) {
    if (key == null || !KEY.matcher(key).matches()) {
      problems.add(path + ".key necesita de 1 a 40 letras minúsculas, dígitos o _");
    } else if (!keys.add(key)) {
      problems.add(path + ".key se repite");
    } else if (criteriaKeys.contains(key)) {
      problems.add(path + ".key se repite con la de un criterio");
    }
  }

  private static void checkText(String text, String path, int max, List<String> problems) {
    if (text == null || text.isBlank()) {
      problems.add(path + " es obligatorio");
    } else if (codePoints(text) > max) {
      problems.add(path + " supera los " + max + " caracteres");
    }
  }

  private static BigDecimal checkWeight(BigDecimal weight, String path, List<String> problems) {
    if (weight != null && weight.scale() > GradingCriteria.MAX_WEIGHT_DECIMALS) {
      problems.add(path + ".weight supera los " + GradingCriteria.MAX_WEIGHT_DECIMALS + " decimales");
      return BigDecimal.ZERO;
    }
    if (weight == null || weight.signum() <= 0 || weight.compareTo(TOTAL_WEIGHT) > 0) {
      problems.add(path + ".weight tiene que ser mayor que 0 y hasta 100");
      return BigDecimal.ZERO;
    }
    return weight;
  }

  private static int codePoints(String text) {
    return text == null ? 0 : text.codePointCount(0, text.length());
  }
}
