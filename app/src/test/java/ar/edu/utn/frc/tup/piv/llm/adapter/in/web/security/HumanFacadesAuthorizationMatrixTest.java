package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;

/** Matriz de autorización de las fachadas humanas que usan los controladores migrados.
 * Ejercita las guardas reales (sin simular la respuesta) con cuatro principales:
 * docente humano, alumno humano, docente solo lectura y servicio con scope sin usuario;
 * más ausencia de identidad. Cubre 2xx, 401 y 403 por fachada. */
class HumanFacadesAuthorizationMatrixTest {

  private static final String TRUSTED_SERVICE = "tutor-service";
  private static final String SCOPE = "tutor:scope";

  private final UUID user = UUID.randomUUID();
  private CourseMembershipPort memberships;
  private CourseAuthorization courses;

  @BeforeEach
  void setUp() {
    memberships = mock(CourseMembershipPort.class);
    courses = new CourseAuthorization(memberships);
  }

  @AfterEach
  void clearContext() {
    SecurityContextHolder.clearContext();
  }

  /** Imita lo que el filtro del Gateway deja en el contexto: {@code X-User-Id},
   * {@code X-User-Roles} y las authorities derivadas del principal. */
  private void authenticateUser(String role) {
    authenticate(user.toString(), user.toString(), List.of(role), "ROLE_" + role);
  }

  private void authenticateServiceWithoutScope() {
    authenticate(TRUSTED_SERVICE, null, List.of(), "another:scope");
  }

  /** Servicio con su scope y sin {@code X-User-Id}: el Gateway nunca manda usuario aquí. */
  private void authenticateServiceWithoutUser() {
    authenticate(TRUSTED_SERVICE, null, List.of(), SCOPE);
  }

  private static void authenticate(
      String name, String userId, List<String> roles, String... authorities) {
    List<GrantedAuthority> granted =
        java.util.Arrays.stream(authorities)
            .map(a -> (GrantedAuthority) new SimpleGrantedAuthority(a))
            .toList();
    var token = UsernamePasswordAuthenticationToken.authenticated(name, null, granted);
    token.setDetails(new GatewayCallerDetails(userId, "req-m", "tp-m", Set.copyOf(roles)));
    SecurityContextHolder.getContext().setAuthentication(token);
  }

  /** Fachadas docentes: aceptan los roles docentes y ADMIN. */
  static Stream<Arguments> teacherFacades() {
    return Stream.of(
        Arguments.of("golden set", (Function<HumanFacadesAuthorizationMatrixTest, Object>)
            t -> new GoldenSetAuthorization().requireHumanTeacher()),
        Arguments.of("tutor", (Function<HumanFacadesAuthorizationMatrixTest, Object>)
            t -> new TutorGatewayAuthorization(TRUSTED_SERVICE, SCOPE).requireHumanTeacher()),
        Arguments.of("rag", (Function<HumanFacadesAuthorizationMatrixTest, Object>)
            t -> new RagGatewayAuthorization(TRUSTED_SERVICE, SCOPE).requireHuman()),
        Arguments.of("calibración", (Function<HumanFacadesAuthorizationMatrixTest, Object>)
            t -> new CalibrationVerificationAuthorization(t.courses).requireHuman()));
  }

  /** Fachadas administrativas: solo ADMIN. */
  static Stream<Arguments> adminFacades() {
    return Stream.of(
        Arguments.of("golden set admin", (Function<HumanFacadesAuthorizationMatrixTest, Object>)
            t -> new GoldenSetAuthorization().requireHumanAdmin()),
        Arguments.of("calibración admin", (Function<HumanFacadesAuthorizationMatrixTest, Object>)
            t -> new CalibrationVerificationAuthorization(t.courses).requireHumanAdmin()));
  }

  @ParameterizedTest(name = "{0}: docente humano -> 2xx")
  @MethodSource("teacherFacades")
  void teacherUserIsAllowed(String facade, Function<HumanFacadesAuthorizationMatrixTest, Object> call) {
    authenticateUser("PROFESSOR");
    assertThat(call.apply(this)).isInstanceOf(CallerIdentity.class);
  }

  @ParameterizedTest(name = "{0}: docente solo lectura -> 2xx (lectura)")
  @MethodSource("teacherFacades")
  void readOnlyTeacherIsAllowedToRead(String facade, Function<HumanFacadesAuthorizationMatrixTest, Object> call) {
    authenticateUser("PROFESSOR_READ_ONLY");
    assertThat(call.apply(this)).isInstanceOf(CallerIdentity.class);
  }

  @ParameterizedTest(name = "{0}: gestor humano -> 2xx")
  @MethodSource("teacherFacades")
  void gestorUserIsAllowed(String facade, Function<HumanFacadesAuthorizationMatrixTest, Object> call) {
    authenticateUser("GESTOR");
    assertThat(call.apply(this)).isInstanceOf(CallerIdentity.class);
  }

  @ParameterizedTest(name = "{0}: admin humano también puede usar flujo docente -> 2xx")
  @MethodSource("teacherFacades")
  void adminUserIsAllowedForTeacherFlow(String facade, Function<HumanFacadesAuthorizationMatrixTest, Object> call) {
    authenticateUser("ADMIN");
    assertThat(call.apply(this)).isInstanceOf(CallerIdentity.class);
  }

  @ParameterizedTest(name = "{0}: alumno humano -> 403")
  @MethodSource("teacherFacades")
  void studentUserIsForbidden(String facade, Function<HumanFacadesAuthorizationMatrixTest, Object> call) {
    authenticateUser("STUDENT");
    assertStatus(() -> call.apply(this), HttpStatus.FORBIDDEN);
  }

  @ParameterizedTest(name = "{0}: servicio con scope sin usuario -> 403")
  @MethodSource("teacherFacades")
  void serviceWithoutUserIsForbidden(String facade, Function<HumanFacadesAuthorizationMatrixTest, Object> call) {
    authenticateServiceWithoutUser();
    assertStatus(() -> call.apply(this), HttpStatus.FORBIDDEN);
  }

  @ParameterizedTest(name = "{0}: principal servicio sin usuario ni roles humanos -> 403")
  @MethodSource("teacherFacades")
  void servicePrincipalWithoutHumanIdentityIsForbidden(
      String facade, Function<HumanFacadesAuthorizationMatrixTest, Object> call) {
    authenticateServiceWithoutScope();
    assertStatus(() -> call.apply(this), HttpStatus.FORBIDDEN);
  }

  @ParameterizedTest(name = "{0}: sin identidad -> 401")
  @MethodSource("teacherFacades")
  void noIdentityIsUnauthorized(String facade, Function<HumanFacadesAuthorizationMatrixTest, Object> call) {
    assertStatus(() -> call.apply(this), HttpStatus.UNAUTHORIZED);
  }

  @ParameterizedTest(name = "{0}: admin -> 2xx")
  @MethodSource("adminFacades")
  void adminUserIsAllowed(String facade, Function<HumanFacadesAuthorizationMatrixTest, Object> call) {
    authenticateUser("ADMIN");
    assertThat(call.apply(this)).isInstanceOf(CallerIdentity.class);
  }

  @ParameterizedTest(name = "{0}: docente no admin -> 403")
  @MethodSource("adminFacades")
  void teacherWithoutAdminIsForbidden(String facade, Function<HumanFacadesAuthorizationMatrixTest, Object> call) {
    authenticateUser("PROFESSOR");
    assertStatus(() -> call.apply(this), HttpStatus.FORBIDDEN);
  }

  @ParameterizedTest(name = "{0}: servicio sin usuario -> 403")
  @MethodSource("adminFacades")
  void serviceWithoutUserIsForbiddenForAdmin(String facade, Function<HumanFacadesAuthorizationMatrixTest, Object> call) {
    authenticateServiceWithoutUser();
    assertStatus(() -> call.apply(this), HttpStatus.FORBIDDEN);
  }

  @ParameterizedTest(name = "{0}: sin identidad -> 401")
  @MethodSource("adminFacades")
  void noIdentityIsUnauthorizedForAdmin(String facade, Function<HumanFacadesAuthorizationMatrixTest, Object> call) {
    assertStatus(() -> call.apply(this), HttpStatus.UNAUTHORIZED);
  }

  @org.junit.jupiter.api.Test
  void readOnlyTeacherPassesMembershipButCannotMutate() {
    authenticateUser("PROFESSOR_READ_ONLY");
    var actor = new GoldenSetAuthorization().requireHumanTeacher();
    UUID course = UUID.randomUUID();
    when(memberships.membership(any(), any(), any()))
        .thenReturn(new CourseMembershipPort.Membership("PROFESSOR_READ_ONLY", "ACTIVE"));

    courses.requireCourseTeacher(course, actor);
    assertStatus(() -> courses.requireCourseMutation(course, actor), HttpStatus.FORBIDDEN);
  }

  @org.junit.jupiter.api.Test
  void activeTeacherWithMembershipCanMutate() {
    authenticateUser("PROFESSOR");
    var actor = new GoldenSetAuthorization().requireHumanTeacher();
    UUID course = UUID.randomUUID();
    when(memberships.membership(any(), any(), any()))
        .thenReturn(new CourseMembershipPort.Membership("TEACHER", "ACTIVE", true, true));

    courses.requireCourseMutation(course, actor);
  }

  @org.junit.jupiter.api.Test
  void gestorWithActiveWritableMembershipCanMutate() {
    authenticateUser("GESTOR");
    var actor = new CalibrationVerificationAuthorization(courses).requireHuman();
    UUID course = UUID.randomUUID();
    when(memberships.membership(any(), any(), any()))
        .thenReturn(new CourseMembershipPort.Membership("GESTOR", "ACTIVE", true, true));

    courses.requireCourseMutation(course, actor);
  }

  @org.junit.jupiter.api.Test
  void readOnlyTeacherWithActiveMembershipCanReadButCannotMutate() {
    authenticateUser("PROFESSOR_READ_ONLY");
    var actor = new CalibrationVerificationAuthorization(courses).requireHuman();
    UUID course = UUID.randomUUID();
    when(memberships.membership(any(), any(), any()))
        .thenReturn(new CourseMembershipPort.Membership("PROFESSOR_READ_ONLY", "ACTIVE", true, false));

    courses.requireCourseTeacher(course, actor);
    assertStatus(() -> courses.requireCourseMutation(course, actor), HttpStatus.FORBIDDEN);
  }

  @org.junit.jupiter.api.Test
  void teacherWithoutMembershipInCourseIsForbiddenEvenWithTheRole() {
    authenticateUser("PROFESSOR");
    var actor = new GoldenSetAuthorization().requireHumanTeacher();
    UUID course = UUID.randomUUID();
    when(memberships.membership(any(), any(), any()))
        .thenReturn(new CourseMembershipPort.Membership("STUDENT", "ACTIVE"));

    assertStatus(() -> courses.requireCourseTeacher(course, actor), HttpStatus.FORBIDDEN);
  }

  /** Roles reales de Cursos con escritura: lectura y mutación permitidas. */
  static Stream<Arguments> writableCourseRoles() {
    return Stream.of(
        Arguments.of("PROFESSOR", "ACTIVE"),
        Arguments.of("GESTOR", "ACTIVE"),
        Arguments.of("TEACHER", "ACTIVE"),
        Arguments.of("DOCENTE", "ACTIVO"));
  }

  /** Membresías que no habilitan ni lectura ni escritura del curso. */
  static Stream<Arguments> forbiddenCourseMemberships() {
    return Stream.of(
        Arguments.of("STUDENT", "ACTIVE"),
        Arguments.of("PROFESSOR", "INACTIVE"),
        Arguments.of("PROFESSOR_READ_ONLY", "INACTIVE"),
        Arguments.of("GESTOR", "INACTIVE"));
  }

  @ParameterizedTest(name = "{0}/{1}: lectura y mutación -> 2xx")
  @MethodSource("writableCourseRoles")
  void writableCourseRolesCanReadAndMutate(String role, String status) {
    CallerIdentity actor = new CallerIdentity("svc", UUID.randomUUID(), null, null);
    UUID course = UUID.randomUUID();
    when(memberships.membership(any(), any(), any()))
        .thenReturn(new CourseMembershipPort.Membership(role, status, true, true));

    courses.requireCourseTeacher(course, actor);
    courses.requireCourseMutation(course, actor);
  }

  @ParameterizedTest(name = "{0}/{1}: lectura y mutación -> 403")
  @MethodSource("forbiddenCourseMemberships")
  void nonTeachingOrInactiveMembershipsAreForbidden(String role, String status) {
    CallerIdentity actor = new CallerIdentity("svc", UUID.randomUUID(), null, null);
    UUID course = UUID.randomUUID();
    when(memberships.membership(any(), any(), any()))
        .thenReturn(new CourseMembershipPort.Membership(role, status, true, true));

    assertStatus(() -> courses.requireCourseTeacher(course, actor), HttpStatus.FORBIDDEN);
    assertStatus(() -> courses.requireCourseMutation(course, actor), HttpStatus.FORBIDDEN);
  }

  @org.junit.jupiter.api.Test
  void readOnlyRoleCanReadButNotMutateEvenWithWritePermission() {
    CallerIdentity actor = new CallerIdentity("svc", UUID.randomUUID(), null, null);
    UUID course = UUID.randomUUID();
    when(memberships.membership(any(), any(), any()))
        .thenReturn(new CourseMembershipPort.Membership(
            "PROFESSOR_READ_ONLY", "ACTIVE", true, true));

    courses.requireCourseTeacher(course, actor);
    assertStatus(() -> courses.requireCourseMutation(course, actor), HttpStatus.FORBIDDEN);
  }

  /** Cursos puede no informar can_write: la lectura (presupuesto, evaluaciones, chat RAG)
   * sigue habilitada y solo la mutación lo exige explícito. */
  @org.junit.jupiter.api.Test
  void missingWritePermissionAllowsReadingButNotMutating() {
    CallerIdentity actor = new CallerIdentity("svc", UUID.randomUUID(), null, null);
    UUID course = UUID.randomUUID();
    when(memberships.membership(any(), any(), any()))
        .thenReturn(new CourseMembershipPort.Membership("PROFESSOR", "ACTIVE"));

    courses.requireCourseTeacher(course, actor);
    assertStatus(() -> courses.requireCourseMutation(course, actor), HttpStatus.FORBIDDEN);
  }

  @org.junit.jupiter.api.Test
  void deniedReadPermissionForbidsReadingEvenForAWritableRole() {
    CallerIdentity actor = new CallerIdentity("svc", UUID.randomUUID(), null, null);
    UUID course = UUID.randomUUID();
    when(memberships.membership(any(), any(), any()))
        .thenReturn(new CourseMembershipPort.Membership("PROFESSOR", "ACTIVE", false, true));

    assertStatus(() -> courses.requireCourseTeacher(course, actor), HttpStatus.FORBIDDEN);
    assertStatus(() -> courses.requireCourseMutation(course, actor), HttpStatus.FORBIDDEN);
  }

  /** El ADMIN del Gateway lee cualquier curso (presupuesto, evaluaciones docentes) sin
   * membresía: es el bypass del guard compartido y no consulta a Cursos. */
  @org.junit.jupiter.api.Test
  void gatewayAdminReadsAnyCourseWithoutAskingCourses() {
    authenticateUser("ADMIN");
    var actor = new GoldenSetAuthorization().requireHumanTeacher();

    courses.requireCourseTeacher(UUID.randomUUID(), actor);

    verify(memberships, never()).membership(any(), any(), any());
  }

  private static void assertStatus(Runnable call, HttpStatus expected) {
    assertThatThrownBy(call::run)
        .isInstanceOfSatisfying(
            CodedException.class,
            e -> assertThat(LlmErrorCode.statusOf(e)).isEqualTo(expected));
  }
}
