package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

// Rúbrica del docente armada con criterios (registro 2026-10-31): de 1 a 10,
// con nombre, descripción y peso que suman 100, como las dimensiones de
// prácticos. El modelo puntúa cada criterio sin ver los pesos; el total y
// la decisión los calcula esta clase, en decimal exacto.
/** @param items criterios en el orden en que los cargó el docente */
public record GradingCriteria(List<GradingCriterion> items) {

  /** Cantidad máxima de criterios. */
  public static final int MAX_CRITERIA = 10;

  /** Largo máximo del nombre de un criterio, en code points. */
  public static final int MAX_NAME = 100;

  /** Largo máximo de la descripción de un criterio, en code points. */
  public static final int MAX_DESCRIPTION = 1000;

  /** Tope de nombres, descripciones e instrucción general juntos, en code points. */
  public static final int MAX_TOTAL_TEXT = 4000;

  /** Umbral por defecto del total redondeado para sugerir correcta. */
  public static final BigDecimal DEFAULT_CORRECT_THRESHOLD = new BigDecimal("0.6");

  /** La misma regla de clave que las dimensiones de prácticos. */
  private static final Pattern KEY = Pattern.compile("[\\p{Ll}\\p{Nd}_]{1,40}");

  /** Los pesos suman exactamente esto. */
  private static final BigDecimal TOTAL_WEIGHT = BigDecimal.valueOf(100);

  /** Tope de decimales para evitar sumas de costo excesivo. */
  private static final int MAX_WEIGHT_DECIMALS = 100;

  /** Decimales del total con los que se decide si es correcta. */
  private static final int DECISION_SCALE = 1;

  /** Copia los criterios y exige las reglas.
   * @throws IllegalArgumentException con el primer motivo si alguna no se cumple */
  public GradingCriteria {
    List<String> problems = problems(items, null);
    if (!problems.isEmpty()) {
      throw new IllegalArgumentException(problems.get(0));
    }
    items = List.copyOf(items);
  }

  /** Todos los motivos por los que los criterios no son válidos, con su ruta
   * ({@code criteria[1].weight}); nunca repiten el texto recibido.
   * @param items criterios tal como llegan
   * @param generalInstructions instrucción general que viaja con ellos, o null
   * @return los motivos; vacía si son válidos */
  public static List<String> problems(List<GradingCriterion> items, String generalInstructions) {
    List<String> problems = new ArrayList<>();
    if (items == null || items.isEmpty() || items.size() > MAX_CRITERIA) {
      problems.add("criteria necesita de 1 a " + MAX_CRITERIA + " criterios");
      return problems;
    }
    Set<String> keys = new HashSet<>();
    BigDecimal weights = BigDecimal.ZERO;
    int text = codePoints(generalInstructions);
    for (int index = 0; index < items.size(); index++) {
      GradingCriterion item = items.get(index);
      String path = "criteria[" + index + "]";
      if (item == null) {
        problems.add(path + " es obligatorio");
        continue;
      }
      checkKey(item.key(), path, keys, problems);
      checkText(item.name(), path + ".name", MAX_NAME, problems);
      checkText(item.description(), path + ".description", MAX_DESCRIPTION, problems);
      weights = weights.add(checkWeight(item.weight(), path, problems));
      text += codePoints(item.name()) + codePoints(item.description());
    }
    if (problems.isEmpty() && weights.compareTo(TOTAL_WEIGHT) != 0) {
      problems.add("los pesos de criteria tienen que sumar 100");
    }
    if (text > MAX_TOTAL_TEXT) {
      problems.add("los nombres y descripciones de criteria junto con grading_instructions superan los "
          + MAX_TOTAL_TEXT + " caracteres");
    }
    return problems;
  }

  // Arma la evaluación con lo que puntuó el modelo: exige un puntaje por
  // criterio, sin faltantes ni extras (si no, IllegalArgumentException), y
  // calcula el total ponderado; score queda sin redondear.
  /** @param scored puntaje y justificación de cada criterio, por clave
   * @param justification justificación general, solo para el docente
   * @param threshold umbral del total redondeado para sugerir correcta
   * @param trace modelo y versión de prompt que lo produjeron
   * @return la evaluación */
  public RubricEvaluation evaluation(Map<String, Scored> scored, String justification, BigDecimal threshold,
      Trace trace) {
    requireThreshold(threshold);
    if (scored == null || !scored.keySet().equals(keys())) {
      throw new IllegalArgumentException("El modelo no puntuó exactamente los criterios pedidos");
    }
    List<CriterionScore> scores = new ArrayList<>();
    BigDecimal total = BigDecimal.ZERO;
    for (GradingCriterion item : items) {
      Scored one = scored.get(item.key());
      scores.add(new CriterionScore(item.key(), item.name(), item.weight(), one.score(), one.justification()));
      total = total.add(item.weight().multiply(BigDecimal.valueOf(one.score())));
    }
    BigDecimal weighted = total.movePointLeft(2);
    return new RubricEvaluation(meets(weighted, threshold), weighted.doubleValue(), justification,
        trace.model(), trace.promptVersion(), scores);
  }

  /** Decisión del registro 2026-10-31: el total se redondea a un decimal (mitad
   * hacia arriba) solo para decidir; 0,55 cuenta como 0,6.
   * @param total total ponderado, de 0 a 1
   * @param threshold umbral, de más de 0 hasta 1
   * @return si el total redondeado llega al umbral */
  public static boolean meets(BigDecimal total, BigDecimal threshold) {
    requireThreshold(threshold);
    return total.setScale(DECISION_SCALE, RoundingMode.HALF_UP).compareTo(threshold) >= 0;
  }

  /** @param threshold umbral configurado
   * @throws IllegalArgumentException si no va de más de 0 hasta 1 */
  public static void requireThreshold(BigDecimal threshold) {
    if (threshold == null || threshold.signum() <= 0 || threshold.compareTo(BigDecimal.ONE) > 0) {
      throw new IllegalArgumentException("El umbral de los criterios va de más de 0 hasta 1");
    }
  }

  private Set<String> keys() {
    Set<String> keys = new HashSet<>();
    items.forEach(item -> keys.add(item.key()));
    return keys;
  }

  private static void checkKey(String key, String path, Set<String> keys, List<String> problems) {
    if (key == null || !KEY.matcher(key).matches()) {
      problems.add(path + ".key necesita de 1 a 40 letras minúsculas, dígitos o _");
    } else if (!keys.add(key)) {
      problems.add(path + ".key se repite");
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
    if (weight != null && weight.scale() > MAX_WEIGHT_DECIMALS) {
      problems.add(path + ".weight supera los " + MAX_WEIGHT_DECIMALS + " decimales");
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

  // Lo que el modelo devolvió para un criterio.
  /** @param score puntaje, de 0 a 1
   * @param justification por qué */
  public record Scored(double score, String justification) { }

  // Trazabilidad del resultado.
  /** @param model modelo que lo produjo
   * @param promptVersion versión del prompt base */
  public record Trace(String model, String promptVersion) {

    /** Exige los dos datos. */
    public Trace {
      Objects.requireNonNull(model, "model");
      Objects.requireNonNull(promptVersion, "promptVersion");
    }
  }
}
