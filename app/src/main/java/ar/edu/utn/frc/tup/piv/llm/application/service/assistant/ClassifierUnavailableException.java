package ar.edu.utn.frc.tup.piv.llm.application.service.assistant;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;

/** The Socratic assistant cannot proceed without intent classification. */
public final class ClassifierUnavailableException extends CodedException {
  private static final long serialVersionUID = 1L;

  /** Creates a safe, fixed error without provider details. */
  public ClassifierUnavailableException() {
    super(CatalogCodes.LLM_ASSISTANT_CLASSIFIER_UNAVAILABLE,
        "El clasificador del asistente no está disponible.");
  }
}
