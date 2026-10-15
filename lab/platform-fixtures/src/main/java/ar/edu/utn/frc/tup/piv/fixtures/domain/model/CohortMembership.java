package ar.edu.utn.frc.tup.piv.fixtures.domain.model;

import java.util.UUID;

/**
 * Membresía de un usuario en una cohorte.
 * @param cohortId identificador de la cohorte
 * @param userId identificador del usuario
 * @param role rol del usuario en la cohorte
 * @param cohortStatus estado de la cohorte (ACTIVE o CLOSED)
 */
public record CohortMembership(UUID cohortId, UUID userId, CohortRole role, String cohortStatus) {
}
