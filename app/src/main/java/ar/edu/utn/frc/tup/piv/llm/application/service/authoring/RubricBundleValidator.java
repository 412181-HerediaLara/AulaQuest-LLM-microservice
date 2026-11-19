package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleValidation;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleViolation;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.DimensionDraft;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidRubricBundleException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.GoldenSetLevelCoverage;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ProposedGoldenCase;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricAnchors;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricBundle;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricBundleV2;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricDimensionSpec;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** Valida un bundle de rúbrica desde cero, nunca confía en el cliente: mismas
 * reglas que el armado manual, errores con su ruta y textos ya anonimizados y
 * neutralizados porque después entran a los prompts del evaluador. */
public final class RubricBundleValidator {
  /** Ruta de la procedencia. */
  private static final String PROVENANCE_PATH = "provenance";
  /** Campo con la versión del esquema. */
  private static final String SCHEMA_VERSION = "schema_version";
  /** Ruta de las dimensiones. */
  private static final String DIMENSIONS_PATH = BundleV1DimensionsReader.DIMENSIONS_PATH;
  /** Campos de la raíz. */
  private static final Set<String> ROOT = Set.of(SCHEMA_VERSION, DIMENSIONS_PATH, "golden_cases", PROVENANCE_PATH);
  /** Campos de la procedencia: informativos, el servidor los reemplaza. */
  private static final Set<String> PROVENANCE = Set.of("origin", "generator_version", "model");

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

  /** Entrada única: despacha por {@code schema_version} (la 1 pasa por
   * {@link #validate}, la 2 la lee {@link RubricBundleV2Reader}).
   * @param root bundle en JSON
   * @return el resultado común, con errores y avisos juntos */
  public static BundleValidation validateAny(JsonNode root) {
    if (root == null || !root.isObject()) {
      return failed("", BundleReader.INVALID_TYPE, "Tiene que ser un objeto JSON con schema_version");
    }
    JsonNode schema = root.get(SCHEMA_VERSION);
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
      RubricBundle bundle = validate(root, null);
      return new BundleValidation(List.of(), coverage(bundle.dimensions(), bundle.goldenCases(), true), bundle, null);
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
    JsonNode schema = bundle.get(SCHEMA_VERSION);
    if (schema == null || !schema.isIntegralNumber() || schema.intValue() != RubricBundle.SCHEMA_VERSION) {
      throw new InvalidRubricBundleException(InvalidRubricBundleException.SCHEMA_UNSUPPORTED,
          List.of(new BundleViolation(SCHEMA_VERSION, BundleReader.INVALID_VALUE, "Solo se admite la versión 1")));
    }
    if (bundle.has(PROVENANCE_PATH)) {
      reader.object(bundle.get(PROVENANCE_PATH), PROVENANCE_PATH, PROVENANCE);
    }
    List<RubricDimensionSpec> dimensions = expected == null
        ? BundleV1DimensionsReader.read(reader, bundle.get(DIMENSIONS_PATH))
        : BundleV1DimensionsReader.readAgainst(reader, bundle.get(DIMENSIONS_PATH), expected);
    List<String> keys = dimensions.stream().map(RubricDimensionSpec::key).toList();
    List<ProposedGoldenCase> cases = keys.isEmpty() ? List.of()
        : BundleCasesReader.read(reader, bundle.get("golden_cases"), keys);
    if (reader.clean() && !keys.isEmpty()) {
      coverage(dimensions, cases, false).forEach(reader::add);
    }
    if (!reader.clean() || keys.isEmpty()) {
      throw new InvalidRubricBundleException(InvalidRubricBundleException.INVALID, reader.violations());
    }
    return new RubricBundle(dimensions, cases, provenance);
  }

  private static List<BundleViolation> coverage(List<RubricDimensionSpec> dimensions,
      List<ProposedGoldenCase> cases, boolean warnings) {
    Map<String, List<Integer>> anchors = new LinkedHashMap<>();
    dimensions.forEach(dimension -> anchors.put(dimension.key(), anchorScores(dimension.anchors())));
    return GoldenSetLevelCoverage.issues(cases.size(),
        cases.stream().map(ProposedGoldenCase::referenceScores).toList(), anchors).stream()
        .filter(issue -> GoldenSetLevelCoverage.isWarning(issue) == warnings)
        .toList();
  }

  private static List<Integer> anchorScores(RubricAnchors anchors) {
    return List.of(anchors.low().referenceScore(), anchors.medium().referenceScore(),
        anchors.high().referenceScore());
  }
}
