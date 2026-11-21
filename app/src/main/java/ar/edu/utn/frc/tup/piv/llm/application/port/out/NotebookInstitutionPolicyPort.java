package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.notebook.InteractionPeriod;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookFileLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.ResetSchedule;
import java.util.Map;

/** Lo que fija la institución (el ADMIN) del cuaderno de la organización del
 * pedido: lo que rige en los cursos que no cambian nada y los máximos que el
 * docente no puede pasar mientras responde con la key de la institución. */
public interface NotebookInstitutionPolicyPort {

  /** @return lo que fija la institución de la organización del pedido */
  Institution current();

  /** @param enabled si el cuaderno está disponible en la organización
   * @param studentKeyAllowed si los cursos pueden dejar usar la key del alumno
   * @param limits defaults y máximos de archivos y preguntas
   * @param reset período, día y hora del reinicio por defecto
   * @param questionPriceCredits precio por pregunta con la key de la institución */
  record Institution(boolean enabled, boolean studentKeyAllowed, Limits limits, ResetSchedule reset,
      long questionPriceCredits) { }

  /** @param files topes de archivos por defecto
   * @param fileCeilings lo más alto que puede fijar el docente en archivos
   * @param interactionDefaults preguntas por defecto de cada período
   * @param interactionCeilings lo más alto que puede fijar el docente por período */
  record Limits(NotebookFileLimits files, NotebookFileLimits fileCeilings,
      Map<InteractionPeriod, Integer> interactionDefaults, Map<InteractionPeriod, Integer> interactionCeilings) {
    /** Copias defensivas. */
    public Limits {
      interactionDefaults = Map.copyOf(interactionDefaults);
      interactionCeilings = Map.copyOf(interactionCeilings);
    }
  }
}
