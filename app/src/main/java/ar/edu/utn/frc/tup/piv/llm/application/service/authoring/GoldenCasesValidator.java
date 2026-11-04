package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleViolation;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.GoldenCasesBundle;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidRubricBundleException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ProposedGoldenCase;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricBundle;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Set;

/** Valida casos de prueba sueltos contra las claves de una rúbrica publicada.
 * Mismas reglas que los casos de un bundle completo: nunca confía en el
 * cliente y junta todos los errores con su ruta. */
final class GoldenCasesValidator {
  /** Ruta de la procedencia. */
  private static final String PROVENANCE_PATH = "provenance";
  /** Campos de la raíz. */
  private static final Set<String> ROOT = Set.of("schema_version", "golden_cases", PROVENANCE_PATH);
  /** Campos de la procedencia: informativos, el servidor los reemplaza. */
  private static final Set<String> PROVENANCE = Set.of("origin", "generator_version", "model");

  private GoldenCasesValidator() {
  }

  /** @param root casos en JSON, con la forma del bundle sin dimensiones
   * @param keys claves de la rúbrica publicada, en orden
   * @param provenance procedencia que fija el servidor
   * @return los casos validados
   * @throws InvalidRubricBundleException con todos los errores */
  static GoldenCasesBundle validate(JsonNode root, List<String> keys, RubricBundle.Provenance provenance) {
    var reader = new BundleReader();
    JsonNode bundle = reader.object(root, "$", ROOT);
    if (bundle == null) {
      throw invalid(reader);
    }
    JsonNode schema = bundle.get("schema_version");
    if (schema == null || !schema.isIntegralNumber() || schema.intValue() != RubricBundle.SCHEMA_VERSION) {
      throw new InvalidRubricBundleException(InvalidRubricBundleException.SCHEMA_UNSUPPORTED,
          List.of(new BundleViolation("schema_version", BundleReader.INVALID_VALUE, "Solo se admite la versión 1")));
    }
    if (bundle.has(PROVENANCE_PATH)) {
      reader.object(bundle.get(PROVENANCE_PATH), PROVENANCE_PATH, PROVENANCE);
    }
    List<ProposedGoldenCase> cases = BundleCasesReader.read(reader, bundle.get("golden_cases"), keys);
    if (!reader.clean()) {
      throw invalid(reader);
    }
    return new GoldenCasesBundle(cases, provenance);
  }

  private static InvalidRubricBundleException invalid(BundleReader reader) {
    return new InvalidRubricBundleException(InvalidRubricBundleException.INVALID, reader.violations());
  }
}
