package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetCaseInput;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetCaseSummary;
import java.util.Optional;
import java.util.UUID;

/** Casos de un Golden Set borrador: cuenta y alta, sin depender del adaptador. */
public interface CourseGoldenSetCasePort {

  /** @param versionId versión de golden set
   * @return cantidad de casos de la versión */
  int countCases(UUID versionId);

  /** @param courseId curso dueño de la versión
   * @param versionId versión de golden set, borrador
   * @param input caso a agregar
   * @return el caso creado, o vacío si la versión no es un borrador del curso */
  Optional<GoldenSetCaseSummary> addDraftCase(
      UUID courseId, UUID versionId, GoldenSetCaseInput input);
}
