package ar.edu.utn.frc.tup.piv.llm.application.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort.Membership;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyMembershipPort.Enabled;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PersonalKeyMembershipReconcilerTest {
  private final PersonalKeyMembershipPort activations = mock(PersonalKeyMembershipPort.class);
  private final CourseMembershipPort membership = mock(CourseMembershipPort.class);
  private final PersonalKeyMembershipReconciler reconciler =
      new PersonalKeyMembershipReconciler(activations, membership, new OrganizationScopeContext());
  private final UUID organization = UUID.randomUUID();
  private final Enabled stays = activation();
  private final Enabled leaves = activation();

  private Enabled activation() {
    return new Enabled(UUID.randomUUID(), organization, UUID.randomUUID(), UUID.randomUUID(), "generator");
  }

  private void answer(Enabled activation, Membership result) {
    when(membership.membership(eq(activation.course()), eq(activation.owner()), any())).thenReturn(result);
  }

  @Test
  void deactivatesWhoIsNoLongerAWritingProfessorAndKeepsTheOthers() {
    when(activations.listEnabled()).thenReturn(List.of(stays, leaves));
    answer(stays, new Membership("PROFESSOR", "ACTIVE", true, true));
    answer(leaves, new Membership("PROFESSOR_READ_ONLY", "ACTIVE", true, false));
    when(activations.deactivateEnabled(leaves.id(), "MEMBERSHIP_LOST")).thenReturn(true);

    assertThat(reconciler.reconcile()).isEqualTo(1);

    verify(activations).deactivateEnabled(leaves.id(), "MEMBERSHIP_LOST");
    verify(activations, never()).deactivateEnabled(eq(stays.id()), any());
  }

  @Test
  void aProfessorWhoLeftTheCourseIsDeactivatedWhetherCoursesAnswersEmptyOrForbidden() {
    when(activations.listEnabled()).thenReturn(List.of(stays, leaves));
    answer(stays, new Membership(null, null));
    when(membership.membership(eq(leaves.course()), eq(leaves.owner()), any()))
        .thenThrow(new CodedException(CatalogCodes.FORBIDDEN, "El actor no pertenece a la cohorte"));
    when(activations.deactivateEnabled(any(), any())).thenReturn(true);

    assertThat(reconciler.reconcile()).isEqualTo(2);
  }

  @Test
  void ifCoursesDoesNotAnswerNothingIsDeactivatedAndTheRunKeepsGoing() {
    when(activations.listEnabled()).thenReturn(List.of(stays, leaves));
    when(membership.membership(eq(stays.course()), eq(stays.owner()), any()))
        .thenThrow(CatalogCodes.unavailable("COURSES_UNAVAILABLE", "courses", new RuntimeException("caído")));
    when(membership.membership(eq(leaves.course()), eq(leaves.owner()), any()))
        .thenThrow(new IllegalStateException("sin organización"));

    assertThat(reconciler.reconcile()).isZero();

    verify(activations, never()).deactivateEnabled(any(), any());
  }

  @Test
  void bindsTheOrganizationOfEachActivationWhileItAsksCourses() {
    List<Optional<UUID>> bound = new ArrayList<>();
    when(activations.listEnabled()).thenReturn(List.of(stays));
    when(membership.membership(any(), any(), any())).thenAnswer(call -> {
      bound.add(OrganizationScopeContext.current());
      return new Membership("PROFESSOR", "ACTIVE", true, true);
    });

    reconciler.reconcile();

    assertThat(bound).containsExactly(Optional.of(organization));
    assertThat(OrganizationScopeContext.current()).isEmpty();
  }

  @Test
  void runSwallowsAFailureSoTheSchedulerSurvives() {
    when(activations.listEnabled()).thenThrow(new IllegalStateException("base caída"));

    reconciler.run();

    verify(activations).listEnabled();
  }
}
