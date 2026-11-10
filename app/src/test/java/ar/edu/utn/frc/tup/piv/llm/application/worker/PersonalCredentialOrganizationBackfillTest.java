package ar.edu.utn.frc.tup.piv.llm.application.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.p4.authz.PermissionSnapshot;
import ar.edu.utn.frc.tup.p4.authz.PermissionSource;
import ar.edu.utn.frc.tup.p4.authz.UsersUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalCredentialOrganizationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalCredentialOrganizationPort.Unassigned;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PersonalCredentialOrganizationBackfillTest {
  private static final UUID ORGANIZATION = UUID.randomUUID();
  private static final UUID TEACHER = UUID.randomUUID();
  private static final UUID OTHER_TEACHER = UUID.randomUUID();
  private static final UUID KEY = UUID.randomUUID();
  private static final UUID SECOND_KEY = UUID.randomUUID();

  private final PersonalCredentialOrganizationPort credentials = mock(PersonalCredentialOrganizationPort.class);
  private final PermissionSource users = mock(PermissionSource.class);
  private final PersonalCredentialOrganizationBackfill job =
      new PersonalCredentialOrganizationBackfill(credentials, users, new OrganizationScopeContext(), 10);

  @Test
  void aTeacherWithOneOrganizationGetsItOnAllTheirKeysAskingUsersOnce() {
    when(credentials.lockUnassigned(10)).thenReturn(List.of(new Unassigned(KEY, TEACHER),
        new Unassigned(SECOND_KEY, TEACHER)));
    when(users.load(TEACHER)).thenReturn(new PermissionSnapshot(TEACHER, ORGANIZATION, 1, Set.of()));
    when(credentials.assign(any(), any())).thenReturn(true);

    assertThat(job.run()).isEqualTo(2);

    verify(credentials).assign(KEY, ORGANIZATION);
    verify(credentials).assign(SECOND_KEY, ORGANIZATION);
    verify(users, times(1)).load(TEACHER);
  }

  @Test
  void aTeacherUsersCannotDecideKeepsTheKeyWithoutOrganization() {
    when(credentials.lockUnassigned(10)).thenReturn(List.of(new Unassigned(KEY, TEACHER),
        new Unassigned(SECOND_KEY, OTHER_TEACHER)));
    when(users.load(TEACHER)).thenThrow(new UsersUnavailableException());
    when(users.load(OTHER_TEACHER)).thenReturn(new PermissionSnapshot(OTHER_TEACHER, null, 1, Set.of()));

    assertThat(job.run()).isZero();

    verify(credentials, never()).assign(any(), any());
  }

  @Test
  void aSecondRunWithNothingPendingChangesNothing() {
    when(credentials.lockUnassigned(10)).thenReturn(List.of());

    assertThat(job.run()).isZero();

    verify(users, never()).load(any());
    verify(credentials, never()).assign(any(), any());
  }

  @Test
  void aKeyAnotherWorkerAlreadyAssignedIsNotCounted() {
    when(credentials.lockUnassigned(10)).thenReturn(List.of(new Unassigned(KEY, TEACHER)));
    when(users.load(TEACHER)).thenReturn(new PermissionSnapshot(TEACHER, ORGANIZATION, 1, Set.of()));
    when(credentials.assign(KEY, ORGANIZATION)).thenReturn(false);

    assertThat(job.run()).isZero();
  }
}
