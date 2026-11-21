package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricAnchors;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricBundleV2.Dimension;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricSpecs;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** Lee las dimensiones de un bundle de esquema 2: clave única, nombre,
 * descripción, peso (se normaliza a 100) y niveles. */
final class BundleDimensionsReader {
  /** Largo máximo de una clave de dimensión, igual que la v1. */
  static final int MAX_KEY = 40;
  /** Largo máximo del nombre de una dimensión. */
  static final int MAX_NAME = 120;
  /** Largo máximo de la descripción de una dimensión. */
  static final int MAX_DESCRIPTION = 1000;
  /** Forma de la clave de una dimensión: snake_case, de 2 a 40 caracteres. */
  static final Pattern DIMENSION_KEY = Pattern.compile("[a-z0-9_]{2,40}");
  /** Dos dimensiones con la misma clave. */
  static final String KEYS_DUPLICATED = "KEYS_DUPLICATED";
  /** Los pesos no sumaban 100 y se normalizaron. */
  static final String WEIGHTS_NORMALIZED = "WEIGHTS_NORMALIZED";
  /** Ruta de la lista de dimensiones. */
  private static final String DIMENSIONS_PATH = "/dimensions";
  /** Campo con la clave de la dimensión. */
  private static final String KEY = "key";
  /** Campo con el nombre de la dimensión. */
  private static final String NAME = "name";
  /** Campo con el peso de la dimensión. */
  private static final String WEIGHT_FIELD = "weight";
  /** Campo con la descripción de la dimensión. */
  private static final String DESCRIPTION = "description";
  /** Cien, el total de los pesos. */
  private static final BigDecimal ONE_HUNDRED = BigDecimal.valueOf(100);
  /** Decimales de los pesos normalizados. */
  private static final int WEIGHT_SCALE = 2;

  private BundleDimensionsReader() {
  }

  /** Dimensiones leídas.
   * @param valid dimensiones armadas
   * @param keys claves leídas
   * @param inherited si no vinieron y se hereda la rúbrica del curso
   */
  record Dimensions(List<Dimension> valid, List<String> keys, boolean inherited) { }

  /** @param issues acumulador de errores y avisos del bundle
   * @param node lista de dimensiones del bundle, o null
   * @param optional si la lista puede faltar (un desafío que hereda la rúbrica)
   * @return las dimensiones válidas y las claves leídas; heredadas si faltaban */
  static Dimensions read(BundleIssues issues, JsonNode node, boolean optional) {
    if (optional && (node == null || node.isNull())) {
      return new Dimensions(List.of(), List.of(), true);
    }
    return read(issues, node);
  }

  /** @param issues acumulador de errores y avisos del bundle
   * @param node lista de dimensiones del bundle, o null
   * @return las dimensiones válidas y las claves leídas */
  static Dimensions read(BundleIssues issues, JsonNode node) {
    JsonNode items = issues.array(DIMENSIONS_PATH, node, 1, RubricSpecs.MAX_DIMENSIONS, "dimensiones");
    if (items == null) {
      return new Dimensions(List.of(), List.of(), false);
    }
    int start = issues.errorCount();
    List<Dimension> valid = new ArrayList<>();
    List<String> keys = new ArrayList<>();
    Set<String> seen = new HashSet<>();
    for (int i = 0; i < items.size(); i++) {
      String path = BundleIssues.pointer(DIMENSIONS_PATH, String.valueOf(i));
      int before = issues.errorCount();
      JsonNode item = issues.object(path, items.get(i), RubricBundleV2Reader.DIMENSION_FIELDS);
      if (item == null) {
        continue;
      }
      String key = uniqueKey(issues, seen, item.get(KEY), path + "/key");
      if (key != null) {
        keys.add(key);
      }
      Dimension dimension = dimension(issues, item, path, key, before);
      if (dimension != null) {
        valid.add(dimension);
      }
    }
    if (issues.errorCount() > start) {
      return new Dimensions(valid, keys, false);
    }
    return new Dimensions(normalized(issues, valid), keys, false);
  }

  /** @param issues acumulador de errores del bundle
   * @param item dimensión a leer
   * @param path ruta de la dimensión
   * @param key clave ya leída, o null
   * @param before cantidad de errores antes de leer esta dimensión
   * @return la dimensión armada; null si tuvo algún error */
  private static Dimension dimension(BundleIssues issues, JsonNode item, String path, String key, int before) {
    String name = issues.requiredText(item.get(NAME), path + "/name", MAX_NAME);
    String description = issues.requiredText(item.get(DESCRIPTION), path + "/description", MAX_DESCRIPTION);
    BigDecimal weight = weight(issues, item.get(WEIGHT_FIELD), path + "/weight");
    RubricAnchors anchors = BundleAnchorsReader.levels(issues, item.get("levels"), path + "/levels", key);
    if (issues.errorCount() > before) {
      return null;
    }
    return new Dimension(key, BundleReader.clean(name), weight, BundleReader.clean(description), anchors);
  }

  /** @param issues acumulador de errores del bundle
   * @param seen claves ya vistas en este bundle
   * @param node clave de la dimensión, o null
   * @param path ruta de la clave
   * @return la clave si es válida y no está repetida; null si no */
  private static String uniqueKey(BundleIssues issues, Set<String> seen, JsonNode node, String path) {
    String key = dimensionKey(issues, node, path);
    if (key != null && !seen.add(key)) {
      issues.error(path, KEYS_DUPLICATED,
          "La clave '" + key + "' está repetida: cada dimensión necesita una clave distinta");
      return null;
    }
    return key;
  }

  private static String dimensionKey(BundleIssues issues, JsonNode node, String path) {
    String key = issues.requiredText(node, path, MAX_KEY);
    if (key == null) {
      return null;
    }
    if (!DIMENSION_KEY.matcher(key).matches()) {
      issues.error(path, BundleReader.INVALID_VALUE,
          "La clave '" + key + "' usa solo minúsculas, dígitos o _ (de 2 a 40 caracteres)");
      return null;
    }
    return key;
  }

  private static BigDecimal weight(BundleIssues issues, JsonNode node, String path) {
    if (node == null || node.isNull()) {
      issues.error(path, BundleReader.REQUIRED, "Falta el peso");
      return null;
    }
    if (!node.isNumber()) {
      issues.error(path, BundleReader.INVALID_TYPE, "Tiene que ser un número");
      return null;
    }
    BigDecimal weight = node.decimalValue();
    if (weight.signum() <= 0) {
      issues.error(path, BundleReader.OUT_OF_RANGE,
          "El peso tiene que ser mayor que 0; llegó " + weight.stripTrailingZeros().toPlainString());
      return null;
    }
    return weight;
  }

  /** Si los pesos no suman 100, los escala a 100 con dos decimales y deja el
   * ajuste del redondeo en la última.
   * @param issues acumulador de avisos y errores del bundle
   * @param dimensions dimensiones con los pesos tal como llegaron
   * @return las dimensiones con pesos que suman 100 */
  private static List<Dimension> normalized(BundleIssues issues, List<Dimension> dimensions) {
    BigDecimal sum = sum(dimensions.stream().map(Dimension::weight).toList());
    if (sum.compareTo(ONE_HUNDRED) == 0) {
      return dimensions;
    }
    issues.warn(DIMENSIONS_PATH, WEIGHTS_NORMALIZED, "Los pesos suman " + sum.stripTrailingZeros().toPlainString()
        + " y se normalizaron a 100 (redondeo a 2 decimales; el ajuste queda en la última dimensión)");
    List<BigDecimal> scaled = scaledTo100(dimensions.stream().map(Dimension::weight).toList());
    List<Dimension> out = new ArrayList<>();
    for (int i = 0; i < dimensions.size(); i++) {
      out.add(withWeight(issues, dimensions.get(i), scaled.get(i), i));
    }
    return out;
  }

  /** Cada peso pasa a su parte de 100 con dos decimales (HALF_UP); el resto del
   * redondeo queda en el último, así la suma es exactamente 100. La usan la
   * importación y la revisión del borrador.
   * @param weights pesos tal como llegaron, todos mayores que 0
   * @return los pesos escalados, en el mismo orden, con suma exacta 100 */
  static List<BigDecimal> scaledTo100(List<BigDecimal> weights) {
    BigDecimal sum = sum(weights);
    List<BigDecimal> scaled = new ArrayList<>();
    BigDecimal assigned = BigDecimal.ZERO;
    for (int i = 0; i < weights.size() - 1; i++) {
      BigDecimal weight = weights.get(i).multiply(ONE_HUNDRED).divide(sum, WEIGHT_SCALE, RoundingMode.HALF_UP);
      scaled.add(weight);
      assigned = assigned.add(weight);
    }
    scaled.add(ONE_HUNDRED.subtract(assigned));
    return scaled;
  }

  private static BigDecimal sum(List<BigDecimal> weights) {
    return weights.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
  }

  private static Dimension withWeight(BundleIssues issues, Dimension dimension, BigDecimal weight, int index) {
    if (weight.signum() <= 0) {
      issues.error(BundleIssues.pointer(BundleIssues.pointer(DIMENSIONS_PATH, String.valueOf(index)), WEIGHT_FIELD),
          BundleReader.OUT_OF_RANGE, "El peso de '" + dimension.key() + "' queda en 0 al normalizar: subilo");
    }
    return new Dimension(dimension.key(), dimension.name(), weight, dimension.description(),
        dimension.anchors());
  }

  /** @param issues errores
   * @param node notas de un caso
   * @param path ruta
   * @return las claves del caso */
    static List<String> inheritedKeys(BundleIssues issues, JsonNode node, String path) {
    List<String> keys = new ArrayList<>();
    if (node != null && node.isObject()) {
      node.fieldNames().forEachRemaining(keys::add);
      if (keys.isEmpty()) {
        issues.error(path, BundleCasesReader.KEYS_MISMATCH, "El caso no trae ninguna nota de referencia");
      }
    }
    return keys;
  }
}
