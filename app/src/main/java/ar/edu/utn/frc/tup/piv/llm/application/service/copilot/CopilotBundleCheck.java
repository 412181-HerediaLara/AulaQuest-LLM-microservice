package ar.edu.utn.frc.tup.piv.llm.application.service.copilot;

import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.RubricBundleValidator;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleValidation;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleViolation;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;

/**
 * Valida el borrador del copiloto con el validador del bundle v2 ({@link
 * RubricBundleValidator#validateAny}). Devuelve errores y avisos con su ruta
 * JSON pointer. No decide si el borrador está completo: un borrador sin casos
 * da error de {@code golden_cases}, y esa es la regla de etapas la que decide
 * cuándo pedirlo.
 */
public final class CopilotBundleCheck {

  private CopilotBundleCheck() {
  }

  /**
   * Resultado de la comprobación.
   * @param errors errores que impiden usar el borrador
   * @param warnings avisos que no lo impiden, como pesos normalizados
   */
  public record Result(List<BundleViolation> errors, List<BundleViolation> warnings) {

    /** Copia defensiva de las listas. */
    public Result {
      errors = List.copyOf(errors);
      warnings = List.copyOf(warnings);
    }

    /** @return si el borrador no tiene errores */
    public boolean valid() {
      return errors.isEmpty();
    }
  }

  /**
   * @param draft borrador completo o parcial en JSON
   * @return errores y avisos del validador del bundle v2
   */
  public static Result check(JsonNode draft) {
    BundleValidation validation = RubricBundleValidator.validateAny(draft);
    return new Result(validation.errors(), validation.warnings());
  }
}
