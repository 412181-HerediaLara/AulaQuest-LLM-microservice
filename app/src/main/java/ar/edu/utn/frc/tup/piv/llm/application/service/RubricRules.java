package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.domain.RubricRejectedException;
import ar.edu.utn.frc.tup.piv.llm.domain.RubricValidator;
import java.util.Collection;

/**
 * Valida las rúbricas con {@link RubricValidator} y traduce sus rechazos de
 * dominio a fallas con código del catálogo, que el dominio no puede lanzar.
 */
public final class RubricRules {

  private RubricRules() {
  }

  /** @param dimensions las cinco dimensiones fijas, con su peso
   * @throws CodedException si faltan o sobran dimensiones o los pesos son inválidos */
  static void validateForPublication(
      Collection<RubricValidator.DimensionDefinition> dimensions) {
    try {
      RubricValidator.validateForPublication(dimensions);
    } catch (RubricRejectedException rejected) {
      throw coded(rejected);
    }
  }

  /** @param dimensions dimensiones libres de una rúbrica modular, con su peso
   * @throws CodedException si no hay dimensiones o los pesos son inválidos */
  static void validateModularRubric(
      Collection<RubricValidator.DimensionCustomDefinition> dimensions) {
    try {
      RubricValidator.validateModularRubric(dimensions);
    } catch (RubricRejectedException rejected) {
      throw coded(rejected);
    }
  }

  /** @param rejected rechazo de dominio de una rúbrica
   * @return la falla con el código del catálogo de la regla incumplida */
  public static CodedException coded(RubricRejectedException rejected) {
    String code = switch (rejected.rule()) {
      case DIMENSIONS_INVALID -> CatalogCodes.LLM_RUBRIC_DIMENSIONS_INVALID;
      case WEIGHTS_INVALID -> CatalogCodes.LLM_RUBRIC_WEIGHTS_INVALID;
    };
    return new CodedException(code, rejected.getMessage(), rejected.params());
  }
}
