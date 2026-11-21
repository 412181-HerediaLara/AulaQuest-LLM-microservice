package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.CourseStudentKeyPolicyService.ModelChoice;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Valida los modelos que un curso pide fijar: proveedor, función y que cada
 * despliegue aparezca una sola vez. Se admiten varios modelos del mismo
 * proveedor y función, en el orden en que vienen. */
final class PolicyChoiceValidator {
  /** Funciones en las que se fija un modelo. */
  private static final Set<String> FUNCTIONS = Set.of(CourseStudentKeyPolicyPort.CODE_AGENT);
  /** Campo de los modelos en los errores de validación. */
  private static final String MODELS_FIELD = "models";

  /** Proveedores admitidos. */
  private final StudentKeyCatalog catalog;

  /** @param catalogParam proveedores admitidos */
  PolicyChoiceValidator(StudentKeyCatalog catalogParam) {
    this.catalog = catalogParam;
  }

  /** @param organization organización del curso
   * @param choices modelos pedidos, en orden */
  void require(UUID organization, List<ModelChoice> choices) {
    require(organization, null, choices);
  }

  /** @param organization organización del curso
   * @param course curso con su catálogo, o {@code null}
   * @param choices modelos pedidos, en orden */
  void require(UUID organization, UUID course, List<ModelChoice> choices) {
    Set<String> deployments = new HashSet<>();
    for (ModelChoice choice : choices) {
      if (CourseStudentKeyPolicyPort.TUTOR.equals(choice.functionOrDefault())) {
        throw CatalogCodes.unprocessable("El tutor socrático no usa keys de alumnos.", MODELS_FIELD,
            ByokModelService.TUTOR_NOT_ALLOWED, Map.of());
      }
      if (catalog.find(organization, choice.provider(), course == null ? List.of() : List.of(course)).isEmpty()) {
        throw invalid("El proveedor no está admitido.");
      }
      if (!FUNCTIONS.contains(choice.functionOrDefault())) {
        throw invalid("La función no es válida.");
      }
      rejectRepeated(deployments, choice);
    }
  }

  /** Rechaza un despliegue repetido, también entre los conservados.
   * @param choices todos los modelos pedidos, en orden */
  static void requireUnique(List<ModelChoice> choices) {
    Set<String> deployments = new HashSet<>();
    choices.forEach(choice -> rejectRepeated(deployments, choice));
  }

  private static void rejectRepeated(Set<String> deployments, ModelChoice choice) {
    boolean repeated = choice.deploymentId() != null
        && !deployments.add(choice.functionOrDefault() + ":" + choice.deploymentId());
    if (repeated) {
      throw invalid("El mismo modelo no puede repetirse.");
    }
  }

  private static RuntimeException invalid(String detail) {
    return CatalogCodes.unprocessable(detail, MODELS_FIELD, CatalogCodes.VALIDATION_INVALID_VALUE, Map.of());
  }
}
