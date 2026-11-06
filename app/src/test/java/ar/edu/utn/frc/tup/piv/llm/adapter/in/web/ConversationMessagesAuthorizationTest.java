package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.TutorGatewayAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.ConversationService;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Message;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;

/** Ramas de {@code GET /conversations/{id}/messages} por principal: servicio de
 * confianza que delega a un docente (rol y cursos asignados) y servicio de
 * confianza que actúa por un alumno (scope y learnerId). Usa la guarda real del
 * tutor; solo el servicio de conversaciones está simulado. */
class ConversationMessagesAuthorizationTest {

  private static final String TRUSTED_SERVICE = "tutor-service";
  private static final String SCOPE = "tutor:scope";

  private final UUID teacher = UUID.randomUUID();
  private final UUID learner = UUID.randomUUID();
  private final UUID courseId = UUID.randomUUID();
  private final UUID conversationId = UUID.randomUUID();
  private final List<Message> messages =
      List.of(new Message(UUID.randomUUID(), conversationId, "alumno", "hola", OffsetDateTime.now()));

  private ConversationService service;
  private ConversationController controller;

  @BeforeEach
  void setUp() {
    service = mock(ConversationService.class);
    controller =
        new ConversationController(service, new TutorGatewayAuthorization(TRUSTED_SERVICE, SCOPE));
  }

  @AfterEach
  void clearContext() {
    SecurityContextHolder.clearContext();
  }

  private static void authenticate(
      String name, GatewayCallerDetails details, String... authorities) {
    List<GrantedAuthority> granted =
        java.util.Arrays.stream(authorities)
            .map(a -> (GrantedAuthority) new SimpleGrantedAuthority(a))
            .toList();
    var token = UsernamePasswordAuthenticationToken.authenticated(name, null, granted);
    token.setDetails(details);
    SecurityContextHolder.getContext().setAuthentication(token);
  }

  private void authenticateService(String delegatedUser) {
    authenticate(
        TRUSTED_SERVICE,
        new GatewayCallerDetails(delegatedUser, "req-9", "tp-9", Set.of(), Set.of()),
        SCOPE);
  }

  private void authenticateTeacherService(String... assignedCourses) {
    authenticate(
        TRUSTED_SERVICE,
        new GatewayCallerDetails(
            teacher.toString(), "req-9", "tp-9", Set.of(assignedCourses), Set.of("PROFESSOR")),
        SCOPE,
        "ROLE_PROFESSOR");
  }

  // --- Rama docente: el acceso lo decide Cursos en el servicio (LLM-003) ---

  @Test
  void teacher_readsAsTheDelegatedTeacherAndTheCourseHeaderIsNotPassedOn() {
    authenticateTeacherService(courseId.toString());
    when(service.messages(eq(conversationId), isNull(), any(CallerIdentity.class)))
        .thenReturn(messages);

    var result = controller.messages(conversationId, null);

    assertThat(result).hasSize(1);
    ArgumentCaptor<CallerIdentity> teacherCaptor = ArgumentCaptor.forClass(CallerIdentity.class);
    verify(service).messages(eq(conversationId), isNull(), teacherCaptor.capture());
    assertThat(teacherCaptor.getValue().delegatedUserId()).isEqualTo(teacher);
  }

  @Test
  void teacher_withoutADelegatedUser_isRejectedAndNoMessagesAreRead() {
    authenticate(
        TRUSTED_SERVICE,
        new GatewayCallerDetails(null, "req-9", "tp-9", Set.of(courseId.toString()), Set.of("PROFESSOR")),
        SCOPE,
        "ROLE_PROFESSOR");

    assertThatThrownBy(() -> controller.messages(conversationId, null))
        .isInstanceOf(CodedException.class);
    verify(service, never()).messages(any(), any(), any());
  }

  @Test
  void teacher_asksForOneLearner_readsAsTheDelegatedTeacher() {
    authenticateTeacherService(courseId.toString());
    when(service.messages(eq(conversationId), eq(teacher), any(CallerIdentity.class)))
        .thenReturn(messages);

    var result = controller.messages(conversationId, teacher);

    assertThat(result).hasSize(1);
    ArgumentCaptor<CallerIdentity> teacherCaptor = ArgumentCaptor.forClass(CallerIdentity.class);
    verify(service).messages(eq(conversationId), eq(teacher), teacherCaptor.capture());
    assertThat(teacherCaptor.getValue().delegatedUserId()).isEqualTo(teacher);
  }

  // --- Rama alumno de servicio confiable ---

  @Test
  void learnerService_returnsMaskedMessages() {
    authenticateService(null);
    when(service.messages(conversationId, learner)).thenReturn(messages);

    var result = controller.messages(conversationId, learner);

    assertThat(result).hasSize(1);
    assertThat(result.get(0).contenido()).isEqualTo("hola");
    verify(service, never()).messages(any(), any(), any());
  }

  @Test
  void learnerService_withoutLearnerBindingIsABadRequest() {
    authenticateService(null);

    assertStatus(() -> controller.messages(conversationId, null), HttpStatus.BAD_REQUEST);
    verify(service, never()).messages(any(), any());
  }

  @Test
  void learnerService_untrustedServiceIs401() {
    authenticate("evil-service", GatewayCallerDetails.empty(), SCOPE);

    assertStatus(() -> controller.messages(conversationId, learner), HttpStatus.UNAUTHORIZED);
  }

  @Test
  void learnerService_missingScopeIs401() {
    authenticate(TRUSTED_SERVICE, GatewayCallerDetails.empty(), "otro:scope");

    assertStatus(() -> controller.messages(conversationId, learner), HttpStatus.UNAUTHORIZED);
  }

  // --- Sin identidad ---

  @Test
  void noIdentityIs401() {
    SecurityContextHolder.clearContext();

    assertStatus(() -> controller.messages(conversationId, learner), HttpStatus.UNAUTHORIZED);
    verify(service, never()).messages(any(), any());
  }

  private static void assertStatus(Runnable call, HttpStatus expected) {
    assertThatThrownBy(call::run)
        .isInstanceOfSatisfying(
            CodedException.class,
            e -> assertThat(LlmErrorCode.statusOf(e)).isEqualTo(expected));
  }
}
