package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.time.Duration;

/** Fuente neutral del tiempo restante de una operación contextual. */
@FunctionalInterface
public interface OperationDeadline {
  /** @return duración no negativa disponible para la operación */
  Duration remaining();
}
