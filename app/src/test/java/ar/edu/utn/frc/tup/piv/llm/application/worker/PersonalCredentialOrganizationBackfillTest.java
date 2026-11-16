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
import java.time.Instant;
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
      new PersonalCredentialOrganizationBackfill(credentials, users, new OrganizationScopeContext(), 10, 5);

  @Test
  void aTeacherWithOneOrganizationGetsItOnAllTheirKeysAskingUsersOnce() {
    when(credentials.lockUnassigned(10, null)).thenReturn(List.of(new Unassigned(KEY, TEACHER, Instant.EPOCH),
        new Unassigned(SECOND_KEY, TEACHER, Instant.EPOCH)));
    when(users.load(TEACHER)).thenReturn(new PermissionSnapshot(TEACHER, ORGANIZATION, 1, Set.of()));
    when(credentials.assign(any(), any())).thenReturn(true);

    assertThat(job.run()).isEqualTo(2);

    verify(credentials).assign(KEY, ORGANIZATION);
    verify(credentials).assign(SECOND_KEY, ORGANIZATION);
    verify(users, times(1)).load(TEACHER);
  }

  @Test
  void aTeacherUsersCannotDecideKeepsTheKeyWithoutOrganization() {
    when(credentials.lockUnassigned(10, null)).thenReturn(List.of(new Unassigned(KEY, TEACHER, Instant.EPOCH),
        new Unassigned(SECOND_KEY, OTHER_TEACHER, Instant.EPOCH)));
    when(users.load(TEACHER)).thenThrow(new UsersUnavailableException());
    when(users.load(OTHER_TEACHER)).thenReturn(new PermissionSnapshot(OTHER_TEACHER, null, 1, Set.of()));

    assertThat(job.run()).isZero();

    verify(credentials, never()).assign(any(), any());
  }

  @Test
  void aSecondRunWithNothingPendingChangesNothing() {
    when(credentials.lockUnassigned(10, null)).thenReturn(List.of());

    assertThat(job.run()).isZero();

    verify(users, never()).load(any());
    verify(credentials, never()).assign(any(), any());
  }

  @Test
  void aKeyAnotherWorkerAlreadyAssignedIsNotCounted() {
    when(credentials.lockUnassigned(10, null)).thenReturn(List.of(new Unassigned(KEY, TEACHER, Instant.EPOCH)));
    when(users.load(TEACHER)).thenReturn(new PermissionSnapshot(TEACHER, ORGANIZATION, 1, Set.of()));
    when(credentials.assign(KEY, ORGANIZATION)).thenReturn(false);

    assertThat(job.run()).isZero();
  }

  @Test
  void keysUsersCannotDecideDoNotStarveTheOnesAfterThem() {
    var small = new PersonalCredentialOrganizationBackfill(credentials, users, new OrganizationScopeContext(), 2, 5);
    UUID stuckA = UUID.randomUUID();
    UUID stuckB = UUID.randomUUID();
    UUID stuckOwner = UUID.randomUUID();
    var first = new Unassigned(stuckA, stuckOwner, Instant.parse("2026-01-01T00:00:00Z"));
    var second = new Unassigned(stuckB, stuckOwner, Instant.parse("2026-01-02T00:00:00Z"));
    var newer = new Unassigned(KEY, TEACHER, Instant.parse("2026-02-01T00:00:00Z"));
    when(credentials.lockUnassigned(2, null)).thenReturn(List.of(first, second));
    when(credentials.lockUnassigned(2, second)).thenReturn(List.of(newer));
    when(users.load(stuckOwner)).thenThrow(new UsersUnavailableException());
    when(users.load(TEACHER)).thenReturn(new PermissionSnapshot(TEACHER, ORGANIZATION, 1, Set.of()));
    when(credentials.assign(KEY, ORGANIZATION)).thenReturn(true);

    assertThat(small.run()).isEqualTo(1);

    verify(credentials).assign(KEY, ORGANIZATION);
    verify(credentials, never()).assign(org.mockito.ArgumentMatchers.eq(stuckA), any());
  }
}
