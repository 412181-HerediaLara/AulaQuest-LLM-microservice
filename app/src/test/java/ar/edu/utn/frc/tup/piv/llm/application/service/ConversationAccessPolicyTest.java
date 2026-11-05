package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort.Membership;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Conversation;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.ConversationOwnershipException;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** LLM-003: el acceso docente a una conversación de cohorte lo confirma
 * Cursos; nunca {@code X-Teacher-Course-Ids}, que manda el cliente. Si Cursos
 * falla, no se concede (fail-closed). */
class ConversationAccessPolicyTest {

  private final UUID cohort = UUID.randomUUID();
  private final UUID learner = UUID.randomUUID();
  private final UUID teacherId = UUID.randomUUID();
  private final UUID conversationId = UUID.randomUUID();
  private final Conversation conversation = new Conversation(
      new Conversation.Identity(conversationId, cohort, learner, UUID.randomUUID()),
      new Conversation.Details("t", Conversation.ESTADO_ABIERTA, OffsetDateTime.now()));
  private final CallerIdentity teacher =
      CallerIdentity.ofUser(teacherId, "req-1", "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01");

  private CourseMembershipPort memberships;
  private ConversationAccessPolicy policy;

  @BeforeEach
  void setUp() {
    memberships = mock(CourseMembershipPort.class);
    policy = new ConversationAccessPolicy(memberships);
  }

  @Test
  void theOwnerLearnerReadsWithoutAskingCourses() {
    assertThatCode(() -> policy.assertCanAccess(conversation, conversationId, learner, null))
        .doesNotThrowAnyException();
    verify(memberships, never()).membership(any(), any(), any());
  }

  @Test
  void aTeacherWithARealMembershipInThatCohortReads() {
    when(memberships.membership(eq(cohort), eq(teacherId), any()))
        .thenReturn(new Membership("PROFESSOR", "ACTIVE"));

    assertThatCode(() -> policy.assertCanAccess(conversation, conversationId, null, teacher))
        .doesNotThrowAnyException();
  }

  @Test
  void aProfessorOfAnotherCohortGetsTheNotFoundOfTheOwnershipRule() {
    // Antes alcanzaba con mandar X-Teacher-Course-Ids con la cohorte ajena.
    when(memberships.membership(eq(cohort), eq(teacherId), any()))
        .thenThrow(new CodedException(CatalogCodes.FORBIDDEN, "El actor no pertenece a la cohorte"));

    assertThatThrownBy(() -> policy.assertCanAccess(conversation, conversationId, null, teacher))
        .isInstanceOf(ConversationOwnershipException.class);
  }

  @Test
  void aStudentMembershipIsNotTeacherAccess() {
    when(memberships.membership(eq(cohort), eq(teacherId), any()))
        .thenReturn(new Membership("STUDENT", "ACTIVE"));

    assertThatThrownBy(() -> policy.assertCanAccess(conversation, conversationId, null, teacher))
        .isInstanceOf(ConversationOwnershipException.class);
  }

  @Test
  void coursesDownIsAServiceUnavailableAndNeverGrants() {
    when(memberships.membership(eq(cohort), eq(teacherId), any()))
        .thenThrow(CatalogCodes.unavailable("Courses no está disponible", "courses",
            new IllegalStateException("caído")));

    assertThatThrownBy(() -> policy.assertCanAccess(conversation, conversationId, null, teacher))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo(CatalogCodes.SERVICE_UNAVAILABLE));
  }

  @Test
  void aCallerWithoutTeacherRoleNeverAsksCourses() {
    assertThatThrownBy(() -> policy.assertCanAccess(conversation, conversationId, teacherId, null))
        .isInstanceOf(ConversationOwnershipException.class);
    verify(memberships, never()).membership(any(), any(), any());
  }

  @Test
  void aTeacherWithoutUserOrWithoutCoursesWiredIsDenied() {
    CallerIdentity noUser = new CallerIdentity("backoffice-service", null, "req", null);

    assertThatThrownBy(() -> policy.assertCanAccess(conversation, conversationId, null, noUser))
        .isInstanceOf(ConversationOwnershipException.class);
    assertThatThrownBy(() -> new ConversationAccessPolicy()
            .assertCanAccess(conversation, conversationId, null, teacher))
        .isInstanceOf(ConversationOwnershipException.class);
  }
}
