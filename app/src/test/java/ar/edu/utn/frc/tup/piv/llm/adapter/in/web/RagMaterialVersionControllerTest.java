package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.TestCourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.RagGatewayAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagMaterialVersionQueryService;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;

/** Las versiones de material las lee el docente con los roles reales de Cursos. */
class RagMaterialVersionControllerTest {
  private static final UUID COHORT = UUID.randomUUID();
  private static final String CONTENT_ID = "material-42";
  private final CallerIdentity actor =
      new CallerIdentity("practice-service", UUID.randomUUID(), null, null);

  private RagMaterialVersionController controller(String role, RagMaterialVersionQueryService versions) {
    RagGatewayAuthorization authorization = mock(RagGatewayAuthorization.class);
    when(authorization.requirePermittedMaterialManager()).thenReturn(actor);
    CourseMembershipPort memberships = mock(CourseMembershipPort.class);
    when(memberships.membership(eq(COHORT), eq(actor.delegatedUserId()), any()))
        .thenReturn(new CourseMembershipPort.Membership(role, "ACTIVE", true, false));
    return new RagMaterialVersionController(
        authorization, TestCourseAuthorization.of(memberships, true), versions);
  }

  @ParameterizedTest
  @ValueSource(strings = {"PROFESSOR", "GESTOR", "PROFESSOR_READ_ONLY", "TEACHER"})
  void theRealCoursesTeacherRolesListMaterialVersions(String role) {
    RagMaterialVersionQueryService versions = mock(RagMaterialVersionQueryService.class);
    when(versions.listVersions(COHORT, CONTENT_ID)).thenReturn(List.of());

    assertThat(controller(role, versions).listVersions(CONTENT_ID, COHORT)).isEmpty();
  }

  @Test
  void aStudentCannotListMaterialVersions() {
    RagMaterialVersionController controller =
        controller("STUDENT", mock(RagMaterialVersionQueryService.class));

    assertThatThrownBy(() -> controller.listVersions(CONTENT_ID, COHORT))
        .isInstanceOfSatisfying(
            CodedException.class,
            ex -> assertThat(LlmErrorCode.statusOf(ex)).isEqualTo(HttpStatus.FORBIDDEN));
  }
}
