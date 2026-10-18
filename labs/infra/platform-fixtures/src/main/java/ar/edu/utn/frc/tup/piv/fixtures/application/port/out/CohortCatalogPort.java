package ar.edu.utn.frc.tup.piv.fixtures.application.port.out;

import ar.edu.utn.frc.tup.piv.fixtures.domain.model.CohortMembership;
import ar.edu.utn.frc.tup.piv.fixtures.domain.model.CohortSummary;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Puerto de salida hacia la persistencia propia de cursos, cohortes y membresías. */
public interface CohortCatalogPort {

  /**
   * Lista las cohortes en las que el usuario tiene membresía.
   * @param userId usuario consultado
   * @return cohortes del usuario, posiblemente vacía
   */
  List<CohortSummary> findCohortsForUser(UUID userId);

  /**
   * Busca la membresía de un usuario en una cohorte.
   * @param cohortId cohorte consultada
   * @param userId usuario consultado
   * @return la membresía si existe
   */
  Optional<CohortMembership> findMembership(UUID cohortId, UUID userId);
}
