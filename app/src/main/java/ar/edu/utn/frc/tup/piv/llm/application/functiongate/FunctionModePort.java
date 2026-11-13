package ar.edu.utn.frc.tup.piv.llm.application.functiongate;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.FunctionMode;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Persistence of organization function modes. */
public interface FunctionModePort {

  /**
   * Stored mode of a function.
   *
   * @param function configured function
   * @param mode organization policy
   * @param updatedBy user that last changed it
   * @param updatedAt moment of the last change
   */
  record Entry(ModelFunction function, FunctionMode mode, UUID updatedBy, Instant updatedAt) {
  }

  /**
   * Looks up the mode of a function in an organization.
   *
   * @param organization organization identifier
   * @param function function to look up
   * @return the stored entry, empty when none was saved
   */
  Optional<Entry> find(UUID organization, ModelFunction function);

  /** Saves (inserts or replaces) the mode of a function in an organization.
   * @param organization organization identifier
   * @param function function to configure
   * @param mode policy to store
   * @param actor user making the change
   * @return the stored entry */
  Entry save(UUID organization, ModelFunction function, FunctionMode mode, UUID actor);
}
