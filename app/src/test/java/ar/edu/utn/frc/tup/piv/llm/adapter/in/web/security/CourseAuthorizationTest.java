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
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMutationDenialReason;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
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
              assertThat(exception.params()).containsEntry("reason", "READ_ONLY_NO_WRITE");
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
              assertThat(exception.params()).containsEntry("reason", "READ_ONLY_NO_WRITE");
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
              assertThat(exception.params()).containsEntry("reason", "ROLE_NOT_AUTHORIZED");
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
              assertThat(exception.params()).containsEntry("reason", "NO_COHORT_ROLE");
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
              assertThat(exception.params()).containsEntry("reason", "NO_COHORT_ROLE");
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
              assertThat(exception.params()).containsEntry("reason", "COHORT_NOT_ACTIVE");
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
                assertThat(exception.params()).containsEntry("reason", "COHORT_NOT_ACTIVE"));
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
              assertThat(exception.params()).containsEntry("reason", "NO_READ_PERMISSION");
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
              assertThat(exception.params()).containsEntry("reason", "NO_COHORT_ROLE");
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

  /** Fija los cinco literales de cable de {@code params.reason}; renombrar
   *  cualquiera de ellos cambia el contrato público silenciosamente. */
  @Test
  void courseMutationDenialReasonFijaLosCincoLiteralesDeCable() {
    CourseMutationDenialReason[] valores = CourseMutationDenialReason.values();
    assertThat(valores)
        .containsExactly(
            CourseMutationDenialReason.NO_COHORT_ROLE,
            CourseMutationDenialReason.COHORT_NOT_ACTIVE,
            CourseMutationDenialReason.NO_READ_PERMISSION,
            CourseMutationDenialReason.READ_ONLY_NO_WRITE,
            CourseMutationDenialReason.ROLE_NOT_AUTHORIZED);
    assertThat(valores).extracting(Enum::name)
        .containsExactly(
            "NO_COHORT_ROLE",
            "COHORT_NOT_ACTIVE",
            "NO_READ_PERMISSION",
            "READ_ONLY_NO_WRITE",
            "ROLE_NOT_AUTHORIZED");
  }

  /** El enum de {@code params.reason} del OpenAPI debe coincidir con el del código. */
  @Test
  void courseMutationDenialReasonCoincideConElEnumDelOpenApi() throws IOException {
    Path yaml = Path.of("docs/contracts/llm-service.openapi.yaml");
    if (!Files.exists(yaml)) {
      yaml = Path.of("..").resolve(yaml);
    }
    String contenido = Files.readString(yaml);
    Matcher m = Pattern.compile(
        "CourseMutationForbiddenProblem:.*?reason:.*?enum: \\[([^\\]]+)\\]", Pattern.DOTALL)
        .matcher(contenido);
    assertThat(m.find()).isTrue();
    List<String> contrato = Arrays.stream(m.group(1).split(",")).map(String::trim).toList();
    assertThat(contrato).containsExactlyElementsOf(
        Arrays.stream(CourseMutationDenialReason.values()).map(Enum::name).toList());
  }

  @ParameterizedTest
  @MethodSource("mutationDenialCases")
  void mutationDenialCubreCadaCombinacion(
      String role, String status, Boolean canRead, Boolean canWrite,
      CourseMutationDenialReason expectedReason) {
    Membership membership = new Membership(role, status, canRead, canWrite);
    Optional<CourseMutationDenialReason> result = membership.mutationDenial();
    if (expectedReason == null) {
      assertThat(result).isEmpty();
    } else {
      assertThat(result).contains(expectedReason);
    }
  }

  static java.util.stream.Stream<Arguments> mutationDenialCases() {
    return java.util.stream.Stream.of(
        Arguments.of(null, "ACTIVE", true, true, CourseMutationDenialReason.NO_COHORT_ROLE),
        Arguments.of("   ", "ACTIVE", true, true, CourseMutationDenialReason.NO_COHORT_ROLE),
        Arguments.of("PROFESSOR", "ARCHIVED", true, true, CourseMutationDenialReason.COHORT_NOT_ACTIVE),
        Arguments.of("STUDENT", "ACTIVE", true, true, CourseMutationDenialReason.ROLE_NOT_AUTHORIZED),
        Arguments.of("PROFESSOR", "ACTIVE", false, true, CourseMutationDenialReason.NO_READ_PERMISSION),
        Arguments.of("PROFESSOR", "ACTIVE", true, false, CourseMutationDenialReason.READ_ONLY_NO_WRITE),
        Arguments.of("PROFESSOR", "ACTIVE", true, null, CourseMutationDenialReason.READ_ONLY_NO_WRITE),
        Arguments.of("PROFESSOR", "DRAFT", true, true, null),
        Arguments.of("TEACHER", "ACTIVE", true, true, null),
        Arguments.of("DOCENTE", "ACTIVO", true, true, null),
        Arguments.of("GESTOR", "ACTIVE", true, true, null)
    );
  }
}
