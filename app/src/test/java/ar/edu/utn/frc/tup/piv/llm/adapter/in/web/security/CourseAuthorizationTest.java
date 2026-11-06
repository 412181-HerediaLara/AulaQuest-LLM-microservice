package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort.Membership;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * Pruebas unitarias para el diagnóstico y autorización defensiva de mutación de cursos.
 */
class CourseAuthorizationTest {

  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID USER = UUID.randomUUID();
  private static final CallerIdentity ACTOR = new CallerIdentity("workbench", USER, "req-1", "tp-1");

  private CourseMembershipPort memberships;
  private CourseAuthorization authorization;

  @BeforeEach
  void setUp() {
    memberships = mock(CourseMembershipPort.class);
    authorization = TestCourseAuthorization.of(memberships);
  }

  @AfterEach
  void tearDown() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void requireCourseMutationRejectsReadOnlyTeacherWithSpecificReason() {
    when(memberships.membership(any(), any(), any()))
        .thenReturn(new Membership("PROFESSOR", "ACTIVE", true, false));

    assertThatThrownBy(() -> authorization.requireCourseMutation(COURSE, ACTOR))
        .isInstanceOfSatisfying(
            CodedException.class,
            exception -> {
              assertThat(LlmErrorCode.statusOf(exception)).isEqualTo(HttpStatus.FORBIDDEN);
              assertThat(exception.getMessage())
                  .isEqualTo("El actor no tiene permisos de escritura en este curso");
              assertThat(exception.params()).containsEntry("courseId", COURSE.toString());
              assertThat(exception.params()).containsEntry("reason", "SOLO_LECTURA_SIN_ESCRITURA");
            });
  }

  @Test
  void requireCourseMutationRejectsNullCanWriteWithSpecificReason() {
    when(memberships.membership(any(), any(), any()))
        .thenReturn(new Membership("PROFESSOR", "ACTIVE", true, null));

    assertThatThrownBy(() -> authorization.requireCourseMutation(COURSE, ACTOR))
        .isInstanceOfSatisfying(
            CodedException.class,
            exception -> {
              assertThat(LlmErrorCode.statusOf(exception)).isEqualTo(HttpStatus.FORBIDDEN);
              assertThat(exception.params()).containsEntry("reason", "SOLO_LECTURA_SIN_ESCRITURA");
            });
  }

  @Test
  void requireCourseMutationRejectsUnauthorizedRoleWithSpecificReason() {
    when(memberships.membership(any(), any(), any()))
        .thenReturn(new Membership("STUDENT", "ACTIVE", true, true));

    assertThatThrownBy(() -> authorization.requireCourseMutation(COURSE, ACTOR))
        .isInstanceOfSatisfying(
            CodedException.class,
            exception -> {
              assertThat(LlmErrorCode.statusOf(exception)).isEqualTo(HttpStatus.FORBIDDEN);
              assertThat(exception.params()).containsEntry("reason", "ROL_NO_AUTORIZADO");
            });
  }

  @Test
  void requireCourseMutationRejectsMissingRoleWithSpecificReason() {
    when(memberships.membership(any(), any(), any()))
        .thenReturn(new Membership(null, "ACTIVE", true, true));

    assertThatThrownBy(() -> authorization.requireCourseMutation(COURSE, ACTOR))
        .isInstanceOfSatisfying(
            CodedException.class,
            exception -> {
              assertThat(LlmErrorCode.statusOf(exception)).isEqualTo(HttpStatus.FORBIDDEN);
              assertThat(exception.params()).containsEntry("reason", "SIN_ROL_EN_COHORTE");
            });
  }

  @Test
  void requireCourseMutationRejectsBlankRoleWithSpecificReason() {
    when(memberships.membership(any(), any(), any()))
        .thenReturn(new Membership("   ", "ACTIVE", true, true));

    assertThatThrownBy(() -> authorization.requireCourseMutation(COURSE, ACTOR))
        .isInstanceOfSatisfying(
            CodedException.class,
            exception -> {
              assertThat(LlmErrorCode.statusOf(exception)).isEqualTo(HttpStatus.FORBIDDEN);
              assertThat(exception.params()).containsEntry("reason", "SIN_ROL_EN_COHORTE");
            });
  }

  @Test
  void requireCourseMutationRejectsArchivedCohortWithSpecificReason() {
    when(memberships.membership(any(), any(), any()))
        .thenReturn(new Membership("PROFESSOR", "ARCHIVED", true, true));

    assertThatThrownBy(() -> authorization.requireCourseMutation(COURSE, ACTOR))
        .isInstanceOfSatisfying(
            CodedException.class,
            exception -> {
              assertThat(LlmErrorCode.statusOf(exception)).isEqualTo(HttpStatus.FORBIDDEN);
              assertThat(exception.params()).containsEntry("reason", "ESTADO_COHORTE_NO_ACTIVA");
            });
  }

  @Test
  void requireCourseMutationReportsArchivedCohortBeforeUnauthorizedRole() {
    when(memberships.membership(any(), any(), any()))
        .thenReturn(new Membership("STUDENT", "ARCHIVED", true, true));

    assertThatThrownBy(() -> authorization.requireCourseMutation(COURSE, ACTOR))
        .isInstanceOfSatisfying(
            CodedException.class,
            exception ->
                assertThat(exception.params()).containsEntry("reason", "ESTADO_COHORTE_NO_ACTIVA"));
  }

  @Test
  void requireCourseMutationGuardRejectionCarriesNoReason() {
    assertThatThrownBy(() -> authorization.requireCourseMutation(COURSE, null))
        .isInstanceOfSatisfying(
            CodedException.class,
            exception -> {
              assertThat(LlmErrorCode.statusOf(exception)).isEqualTo(HttpStatus.FORBIDDEN);
              assertThat(exception.params()).doesNotContainKey("reason");
            });
  }

  @Test
  void requireCourseMutationRejectsMissingReadPermissionWithSpecificReason() {
    when(memberships.membership(any(), any(), any()))
        .thenReturn(new Membership("PROFESSOR", "ACTIVE", false, true));

    assertThatThrownBy(() -> authorization.requireCourseMutation(COURSE, ACTOR))
        .isInstanceOfSatisfying(
            CodedException.class,
            exception -> {
              assertThat(LlmErrorCode.statusOf(exception)).isEqualTo(HttpStatus.FORBIDDEN);
              assertThat(exception.params()).containsEntry("reason", "SIN_PERMISO_LECTURA");
            });
  }

  @Test
  void requireCourseMutationRejectsNullMembershipWithSpecificReason() {
    when(memberships.membership(any(), any(), any())).thenReturn(null);

    assertThatThrownBy(() -> authorization.requireCourseMutation(COURSE, ACTOR))
        .isInstanceOfSatisfying(
            CodedException.class,
            exception -> {
              assertThat(LlmErrorCode.statusOf(exception)).isEqualTo(HttpStatus.FORBIDDEN);
              assertThat(exception.params()).containsEntry("reason", "SIN_ROL_EN_COHORTE");
            });
  }

  @Test
  void requireCourseMutationAllowsWriterRolesInActiveAndDraftCohorts() {
    for (String role : new String[] {"PROFESSOR", "TEACHER", "DOCENTE", "GESTOR"}) {
      for (String status : new String[] {"ACTIVE", "ACTIVO", "DRAFT"}) {
        when(memberships.membership(any(), any(), any()))
            .thenReturn(new Membership(role, status, true, true));

        assertThatCode(() -> authorization.requireCourseMutation(COURSE, ACTOR))
            .doesNotThrowAnyException();
      }
    }
  }

  @Test
  void requireCourseMutationAllowsAdminWithoutConsultingMembership() {
    UUID adminId = UUID.randomUUID();
    var auth = new UsernamePasswordAuthenticationToken(
        adminId.toString(),
        null,
        java.util.List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
    auth.setDetails(new GatewayCallerDetails(null, "req-u", "tp-u", Set.of(), Set.of("ADMIN")));
    SecurityContextHolder.getContext().setAuthentication(auth);

    var adminActor = GatewayUserSupport.gatewayUser().orElseThrow();
    var adminAuth = TestCourseAuthorization.of(memberships, true, () -> true);

    assertThatCode(() -> adminAuth.requireCourseMutation(COURSE, adminActor))
        .doesNotThrowAnyException();
    verifyNoInteractions(memberships);
  }
}
