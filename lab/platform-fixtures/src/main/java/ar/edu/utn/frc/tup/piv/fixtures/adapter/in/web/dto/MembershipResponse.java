package ar.edu.utn.frc.tup.piv.fixtures.adapter.in.web.dto;

import ar.edu.utn.frc.tup.piv.fixtures.domain.model.CohortMembership;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Membresía consumida por courses-service vía el Gateway.
 * @param role rol del usuario en la cohorte
 * @param cohortStatus estado de la cohorte
 * @param canRead si el usuario puede leer la cohorte
 * @param canWrite si el usuario puede escribir en la cohorte
 */
public record MembershipResponse(
    String role,
    @JsonProperty("cohort_status") String cohortStatus,
    @JsonProperty("can_read") boolean canRead,
    @JsonProperty("can_write") boolean canWrite) {

  /**
   * @param membership membresía de dominio
   * @return respuesta HTTP con permisos derivados del rol
   */
  public static MembershipResponse fromDomain(CohortMembership membership) {
    return new MembershipResponse(
        membership.role().name(),
        membership.cohortStatus(),
        membership.role().canRead(),
        membership.role().canWrite());
  }
}
