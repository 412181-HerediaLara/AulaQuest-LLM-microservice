package ar.edu.utn.frc.tup.piv.fixtures.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class CohortRoleTest {

  @Test
  void gestorYProfesorPuedenLeerYEscribir() {
    assertThat(CohortRole.GESTOR.canRead()).isTrue();
    assertThat(CohortRole.GESTOR.canWrite()).isTrue();
    assertThat(CohortRole.PROFESSOR.canRead()).isTrue();
    assertThat(CohortRole.PROFESSOR.canWrite()).isTrue();
  }

  @Test
  void profesorDeSoloLecturaSoloPuedeLeer() {
    assertThat(CohortRole.PROFESSOR_READ_ONLY.canRead()).isTrue();
    assertThat(CohortRole.PROFESSOR_READ_ONLY.canWrite()).isFalse();
  }
}
