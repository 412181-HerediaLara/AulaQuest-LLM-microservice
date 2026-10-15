package ar.edu.utn.frc.tup.piv.fixtures.application.service;

import ar.edu.utn.frc.tup.piv.fixtures.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.fixtures.application.port.out.CohortCatalogPort;
import ar.edu.utn.frc.tup.piv.fixtures.domain.model.CohortMembership;
import ar.edu.utn.frc.tup.piv.fixtures.domain.model.CohortSummary;
import java.util.List;
import java.util.UUID;

/** Casos de uso de consulta de cohortes y membresías. */
public final class CourseCohortService {

  /** Puerto de consulta del catálogo. */
  private final CohortCatalogPort catalog;

  /**
   * @param catalogParam puerto de consulta del catálogo de cohortes
   */
  public CourseCohortService(CohortCatalogPort catalogParam) {
    this.catalog = catalogParam;
  }

  /**
   * @param userId usuario autenticado por el Gateway
   * @return cohortes del usuario
   */
  public List<CohortSummary> cohortsOf(UUID userId) {
    return catalog.findCohortsForUser(userId);
  }

  /**
   * @param cohortId cohorte consultada
   * @param userId usuario consultado
   * @return membresía del usuario en la cohorte
   * @throws ResourceNotFoundException si el usuario no pertenece a la cohorte
   */
  public CohortMembership membershipOf(UUID cohortId, UUID userId) {
    return catalog.findMembership(cohortId, userId)
        .orElseThrow(() -> new ResourceNotFoundException("El usuario no pertenece a la cohorte indicada"));
  }
}
