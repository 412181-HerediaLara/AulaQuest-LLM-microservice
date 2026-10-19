package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort.Membership;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Cursos informa en la membresía el estado de la cohorte. Un docente prepara una
 * cohorte en borrador (la calibra antes de activarla con IA), así que DRAFT tiene que
 * dejarlo leer y, con permiso de escritura, mutar; una cohorte archivada no. */
class CourseMembershipDraftCohortTest {

  @ParameterizedTest(name = "{0} en {1}: lee={2}, muta={3}")
  @CsvSource({
    "PROFESSOR, DRAFT, true, true",
    "GESTOR, DRAFT, true, true",
    "PROFESSOR_READ_ONLY, DRAFT, true, false",
    "PROFESSOR, ACTIVE, true, true",
    "PROFESSOR, ACTIVO, true, true",
    "PROFESSOR, draft, true, true",
    "PROFESSOR, , false, false",
    "PROFESSOR, ARCHIVED, false, false",
    "GESTOR, ARCHIVED, false, false",
  })
  void aTeacherPreparesADraftCohortButNotAnArchivedOne(
      String role, String cohortStatus, boolean reads, boolean mutates) {
    boolean writer = !"PROFESSOR_READ_ONLY".equals(role);
    Membership membership = new Membership(role, cohortStatus, true, writer);

    assertThat(membership.isActiveCourseTeacher()).isEqualTo(reads);
    assertThat(membership.canMutate()).isEqualTo(mutates);
  }

  @ParameterizedTest(name = "{0} en DRAFT no cambia")
  @CsvSource({"STUDENT", "PROFESSOR"})
  void aDraftCohortStaysClosedForStudentsAndTheGenerator(String role) {
    Membership membership = new Membership(role, "DRAFT", true, true);

    assertThat(membership.isActiveStudent()).isFalse();
    assertThat(membership.isActiveGenerationTeacher()).isFalse();
  }

  @ParameterizedTest(name = "sin permiso de escritura en {0}")
  @CsvSource({"DRAFT", "ACTIVE"})
  void withoutWritePermissionATeacherOnlyReads(String cohortStatus) {
    Membership membership = new Membership("PROFESSOR", cohortStatus, true, false);

    assertThat(membership.isActiveCourseTeacher()).isTrue();
    assertThat(membership.canMutate()).isFalse();
  }
}
