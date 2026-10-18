package ar.edu.utn.frc.tup.piv.fixtures.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.fixtures.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.fixtures.application.port.out.CohortCatalogPort;
import ar.edu.utn.frc.tup.piv.fixtures.domain.model.CohortMembership;
import ar.edu.utn.frc.tup.piv.fixtures.domain.model.CohortRole;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CourseCohortServiceTest {

  private final UUID cohort = UUID.randomUUID();
  private final UUID user = UUID.randomUUID();
  private final CohortCatalogPort catalog = mock(CohortCatalogPort.class);
  private final CourseCohortService service = new CourseCohortService(catalog);

  @Test
  void membresiaExistenteSeDevuelve() {
    var membership = new CohortMembership(cohort, user, CohortRole.GESTOR, "ACTIVE");
    when(catalog.findMembership(cohort, user)).thenReturn(Optional.of(membership));

    assertThat(service.membershipOf(cohort, user)).isEqualTo(membership);
  }

  @Test
  void membresiaInexistenteLanzaNotFound() {
    when(catalog.findMembership(cohort, user)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.membershipOf(cohort, user))
        .isInstanceOf(ResourceNotFoundException.class);
  }

  @Test
  void cohortesDelUsuarioDelegaEnElPuerto() {
    when(catalog.findCohortsForUser(user)).thenReturn(List.of());

    assertThat(service.cohortsOf(user)).isEmpty();
  }
}
