package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionPolicyHistoryEntry;
import java.util.List;
import java.util.UUID;

/** Historial solo de inserción de la política (M2). */
public interface FunctionPolicyHistoryPort {
  /**
   * @param entry registro a agregar; si no trae hora la fija la base
   */
  void append(FunctionPolicyHistoryEntry entry);

  /**
   * @param organizationId organización
   * @param function función
   * @return los registros de la función, del más viejo al más nuevo
   */
  List<FunctionPolicyHistoryEntry> list(UUID organizationId, ModelFunction function);

  /** Historial limitado a una excepción por curso.
   * @param organizationId organización
   * @param function función
   * @param courseId cohorte
   * @return entradas asociadas al curso */
  default List<FunctionPolicyHistoryEntry> listCourse(UUID organizationId, ModelFunction function, UUID courseId) {
    return list(organizationId, function).stream()
        .filter(entry -> courseId.equals(entry.courseCohortId())).toList();
  }
}
