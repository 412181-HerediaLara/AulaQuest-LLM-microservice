package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import org.assertj.core.api.ThrowingConsumer;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.springframework.http.HttpStatus;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;

/**
 * Membresías de curso reales (con {@link CourseAuthorization} verdadero) para probar la diferencia
 * entre docente con y sin permiso de escritura, sin simularla con un mock de la autorización.
 */
public final class CourseMembershipFixtures {

  private CourseMembershipFixtures() {
  }

  /** Docente activo con permiso de escritura. */
  public static CourseAuthorization writerTeacher() {
    return withMembership(new CourseMembershipPort.Membership("PROFESSOR", "ACTIVE", true, true));
  }

  /** Docente activo de solo lectura: canMutate es falso. */
  public static CourseAuthorization readOnlyTeacher() {
    return withMembership(
        new CourseMembershipPort.Membership("PROFESSOR_READ_ONLY", "ACTIVE", true, false));
  }

  /** Verifica el 403 de escritura: estado FORBIDDEN y mensaje que menciona el permiso. */
  public static void assertWriteForbidden(ThrowingCallable call) {
    assertThatThrownBy(call)
        .isInstanceOfSatisfying(
            CodedException.class,
            (ThrowingConsumer<CodedException>) ex -> {
              assertThat(LlmErrorCode.statusOf(ex)).isEqualTo(HttpStatus.FORBIDDEN);
              assertThat(ex.getMessage()).contains("permisos de escritura");
            });
  }

  private static CourseAuthorization withMembership(CourseMembershipPort.Membership membership) {
    CourseMembershipPort memberships = mock(CourseMembershipPort.class);
    when(memberships.membership(any(), any(), any())).thenReturn(membership);
    return TestCourseAuthorization.of(memberships);
  }
}
