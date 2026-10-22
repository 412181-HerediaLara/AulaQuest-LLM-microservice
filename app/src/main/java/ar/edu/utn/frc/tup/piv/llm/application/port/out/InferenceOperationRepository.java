package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceKey;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation;
import java.util.Optional;

/** Operaciones de inferencia guardadas. Sin adaptador JDBC todavía: la tabla
 * depende de la retención y los nombres que confirme Desafíos Prácticos. */
public interface InferenceOperationRepository {

  /** @param key identidad
   * @return la operación, si existe */
  Optional<InferenceOperation> find(InferenceKey key);

  /** @param operation operación nueva
   * @return si se guardó (false si ya había una con esa identidad) */
  boolean insert(InferenceOperation operation);

  /** Reemplaza solo si la guardada sigue en el estado de {@code current}.
   * @param current operación leída
   * @param next operación nueva
   * @return si se reemplazó */
  boolean replace(InferenceOperation current, InferenceOperation next);
}
