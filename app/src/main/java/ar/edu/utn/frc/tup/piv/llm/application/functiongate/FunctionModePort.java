package ar.edu.utn.frc.tup.piv.llm.application.functiongate;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.FunctionMode;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Persistence of organization function modes. */
public interface FunctionModePort {
  record Entry(ModelFunction function, FunctionMode mode, UUID updatedBy, Instant updatedAt) { }
  Optional<Entry> find(UUID organization, ModelFunction function);
  Entry save(UUID organization, ModelFunction function, FunctionMode mode, UUID actor);
}
