package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.domain.RubricRejectedException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleValidation;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleViolation;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.DimensionDraft;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidRubricBundleException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ProposedGoldenCase;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricAnchors;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricBundle;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricBundleV2;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricDimensionSpec;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricSpecs;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Valida un bundle de rúbrica desde cero, nunca confía en el cliente: mismas
 * reglas que el armado manual, errores con su ruta y textos ya anonimizados y
 * neutralizados porque después entran a los prompts del evaluador. */
public final class RubricBundleValidator {
  /** Ruta de la procedencia. */
  private static final String PROVENANCE_PATH = "provenance";
  /** Sufijo de la clave de una dimensión. */
  private static final String KEY_SUFFIX = ".key";
  /** Campos de la raíz. */
  private static final Set<String> ROOT = Set.of("schema_version", "dimensions", "golden_cases", PROVENANCE_PATH);
  /** Campos de una dimensión. */
  private static final Set<String> DIMENSION_FIELDS = Set.of("key", "name", "weight", "description", "levels");
  /** Campos de la procedencia: informativos, el servidor los reemplaza. */
  private static final Set<String> PROVENANCE = Set.of("origin", "generator_version", "model");
  /** Ruta de las dimensiones. */
  private static final String DIMENSIONS_PATH = "dimensions";
  /** Largo máximo del nombre. */
  private static final int MAX_NAME = 120;
  /** Largo máximo de la descripción. */
  private static final int MAX_DESCRIPTION = 1000;
  /** Largo máximo de una clave (la forma la valida el dominio). */
  private static final int MAX_KEY = 40;

  private RubricBundleValidator() {
  }

  /** Bundle completo, tal como lo revisó la persona (confirmación).
   * @param root bundle en JSON
   * @param provenance procedencia que fija el servidor
   * @return el bundle validado
   * @throws InvalidRubricBundleException con todos los errores */
  public static RubricBundle validate(JsonNode root, RubricBundle.Provenance provenance) {
    return read(root, null, provenance);
  }

  /** Bundle pegado desde una IA externa: nombre, peso y descripción salen de
   * las dimensiones del pedido, del JSON solo se toman claves y niveles.
   * @param root bundle en JSON
   * @param dimensions dimensiones del pedido, ya validadas
   * @param provenance procedencia que fija el servidor
   * @return el bundle validado */
  public static RubricBundle validateAgainst(JsonNode root, List<DimensionDraft> dimensions,
      RubricBundle.Provenance provenance) {
    return read(root, List.copyOf(dimensions), provenance);
  }

  /** Punto de entrada único para cualquier versión admitida: despacha por
   * {@code schema_version}. La versión 1 pasa por {@link #validate} sin
   * cambios; la 2 la lee {@link RubricBundleV2Reader}. Devuelve errores y
   * avisos juntos, con rutas JSON pointer en la v2.
   * @param root bundle en JSON
   * @return el resultado común; {@link BundleValidation#valid()} indica si
   *     quedó armado el bundle */
  public static BundleValidation validateAny(JsonNode root) {
    if (root == null || !root.isObject()) {
      return failed("", BundleReader.INVALID_TYPE, "Tiene que ser un objeto JSON con schema_version");
    }
    JsonNode schema = root.get("schema_version");
    if (schema == null || schema.isNull()) {
      return failed("/schema_version", BundleReader.REQUIRED, "Falta schema_version: usá 1 o 2");
    }
    if (isVersion(schema, RubricBundleV2.SCHEMA_VERSION)) {
      return RubricBundleV2Reader.read(root);
    }
    if (!isVersion(schema, RubricBundle.SCHEMA_VERSION)) {
      return failed("/schema_version", InvalidRubricBundleException.SCHEMA_UNSUPPORTED,
          "Solo se admiten las versiones 1 y 2 de schema_version");
    }
    try {
      return new BundleValidation(List.of(), List.of(), validate(root, null), null);
    } catch (InvalidRubricBundleException invalid) {
      return new BundleValidation(invalid.violations(), List.of(), null, null);
    }
  }

  private static boolean isVersion(JsonNode node, int version) {
    return node.isIntegralNumber() && node.canConvertToInt() && node.intValue() == version;
  }

  private static BundleValidation failed(String path, String code, String message) {
    return new BundleValidation(List.of(new BundleViolation(path, code, message)), List.of(), null, null);
  }

  private static RubricBundle read(JsonNode root, List<DimensionDraft> expected, RubricBundle.Provenance provenance) {
    var reader = new BundleReader();
    JsonNode bundle = reader.object(root, "$", ROOT);
    if (bundle == null) {
      throw new InvalidRubricBundleException(InvalidRubricBundleException.INVALID, reader.violations());
    }
    JsonNode schema = bundle.get("schema_version");
    if (schema == null || !schema.isIntegralNumber() || schema.intValue() != RubricBundle.SCHEMA_VERSION) {
      throw new InvalidRubricBundleException(InvalidRubricBundleException.SCHEMA_UNSUPPORTED,
          List.of(new BundleViolation("schema_version", BundleReader.INVALID_VALUE, "Solo se admite la versión 1")));
    }
    if (bundle.has(PROVENANCE_PATH)) {
      reader.object(bundle.get(PROVENANCE_PATH), PROVENANCE_PATH, PROVENANCE);
    }
    List<RubricDimensionSpec> dimensions = expected == null
        ? dimensions(reader, bundle.get(DIMENSIONS_PATH))
        : dimensionsAgainst(reader, bundle.get(DIMENSIONS_PATH), expected);
    List<String> keys = dimensions.stream().map(RubricDimensionSpec::key).toList();
    List<ProposedGoldenCase> cases = keys.isEmpty() ? List.of()
        : BundleCasesReader.read(reader, bundle.get("golden_cases"), keys);
    if (!reader.clean() || keys.isEmpty()) {
      throw new InvalidRubricBundleException(InvalidRubricBundleException.INVALID, reader.violations());
    }
    return new RubricBundle(dimensions, cases, provenance);
  }

  private static List<RubricDimensionSpec> dimensions(BundleReader reader, JsonNode node) {
    JsonNode items = reader.array(node, DIMENSIONS_PATH, 1, RubricSpecs.MAX_DIMENSIONS);
    List<RubricDimensionSpec> specs = new ArrayList<>();
    if (items == null) {
      return specs;
    }
    for (int i = 0; i < items.size(); i++) {
      RubricDimensionSpec spec = dimension(reader, items.get(i), DIMENSIONS_PATH + "[" + i + "]");
      if (spec != null) {
        specs.add(spec);
      }
    }
    if (specs.size() != items.size()) {
      return List.of();
    }
    return checkedTogether(reader, specs);
  }

  private static RubricDimensionSpec dimension(BundleReader reader, JsonNode node, String path) {
    JsonNode item = reader.object(node, path, DIMENSION_FIELDS);
    if (item == null) {
      return null;
    }
    String key = reader.requiredText(item.get("key"), path + KEY_SUFFIX, MAX_KEY);
    String name = reader.requiredText(item.get("name"), path + ".name", MAX_NAME);
    String description = reader.requiredText(item.get("description"), path + ".description", MAX_DESCRIPTION);
    BigDecimal weight = weight(reader, item.get("weight"), path + ".weight");
    RubricAnchors anchors = BundleLevelsReader.read(reader, item.get("levels"), path + ".levels");
    if (key == null || name == null || description == null || weight == null || anchors == null) {
      return null;
    }
    try {
      return new DimensionDraft(key, BundleReader.clean(name), weight, BundleReader.clean(description))
          .withAnchors(anchors);
    } catch (IllegalArgumentException invalid) {
      reader.add(path + KEY_SUFFIX, BundleReader.INVALID_VALUE, "La clave usa minúsculas, dígitos o _ (máx. 40)");
      return null;
    }
  }

  private static BigDecimal weight(BundleReader reader, JsonNode node, String path) {
    if (node == null || node.isNull()) {
      reader.add(path, BundleReader.REQUIRED, "Falta el peso");
      return null;
    }
    if (!node.isNumber()) {
      reader.add(path, BundleReader.INVALID_TYPE, "Tiene que ser un número");
      return null;
    }
    return node.decimalValue();
  }

  private static List<RubricDimensionSpec> checkedTogether(BundleReader reader, List<RubricDimensionSpec> specs) {
    try {
      RubricSpecs.validated(specs);
      return specs;
    } catch (RubricRejectedException rejected) {
      reader.add(DIMENSIONS_PATH, rejected.rule().name(), rejected.getMessage());
      return List.of();
    }
  }

  private static List<RubricDimensionSpec> dimensionsAgainst(BundleReader reader, JsonNode node,
      List<DimensionDraft> expected) {
    JsonNode items = reader.array(node, DIMENSIONS_PATH, expected.size(), expected.size());
    if (items == null) {
      return List.of();
    }
    Map<String, DimensionDraft> byKey = new LinkedHashMap<>();
    expected.forEach(d -> byKey.put(d.key(), d));
    Map<String, RubricAnchors> levels = new LinkedHashMap<>();
    for (int i = 0; i < items.size(); i++) {
      String path = DIMENSIONS_PATH + "[" + i + "]";
      JsonNode item = reader.object(items.get(i), path, DIMENSION_FIELDS);
      String key = item == null ? null : reader.requiredText(item.get("key"), path + KEY_SUFFIX, MAX_KEY);
      if (key != null && (!byKey.containsKey(key) || levels.containsKey(key))) {
        reader.add(path + KEY_SUFFIX, BundleCasesReader.KEYS_MISMATCH, "Clave desconocida o repetida");
      } else if (key != null) {
        RubricAnchors anchors = BundleLevelsReader.read(reader, item.get("levels"), path + ".levels");
        levels.put(key, anchors);
      }
    }
    if (!reader.clean() || levels.containsValue(null) || levels.size() != expected.size()) {
      return List.of();
    }
    return expected.stream().map(d -> d.withAnchors(levels.get(d.key()))).toList();
  }
}
