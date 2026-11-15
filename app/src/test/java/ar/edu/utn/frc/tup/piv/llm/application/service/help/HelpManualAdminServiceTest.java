package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpManualRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManual;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpSourceFormat;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualConflictException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpScope;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class HelpManualAdminServiceTest {

  private HelpManualRepositoryPort repository;
  private HelpManualAdminService adminService;

  @BeforeEach
  void setUp() {
    repository = mock(HelpManualRepositoryPort.class);
    adminService = new HelpManualAdminService(repository);
  }

  @Test
  void listDelegatesToRepository() {
    HelpAudience audience = HelpAudience.STUDENT;
    HelpManualStatus status = HelpManualStatus.ACTIVE;
    UUID orgId = UUID.randomUUID();

    HelpManual manual = new HelpManual(
        UUID.randomUUID(), HelpScope.ORGANIZATION, orgId, audience, 1, status,
        "manual.pdf", 100, 1, 1, new byte[0], null, UUID.randomUUID(), Instant.now(), Instant.now(), HelpSourceFormat.PDF, null);
    when(repository.findAll(audience, status, orgId)).thenReturn(List.of(manual));

    List<HelpManual> result = adminService.list(audience, status, orgId);

    assertThat(result).containsExactly(manual);
    verify(repository).findAll(audience, status, orgId);
  }

  private HelpManual manualWith(UUID id, HelpManualStatus status) {
    return new HelpManual(
        id, HelpScope.PLATFORM, null, HelpAudience.STUDENT, 1, status,
        "manual.pdf", 100, 1, 1, new byte[0], null, UUID.randomUUID(), Instant.now(), Instant.now(), HelpSourceFormat.PDF, null);
  }

  @Test
  void removeDeletesAFailedManual() {
    UUID manualId = UUID.randomUUID();
    when(repository.findSummaryById(manualId)).thenReturn(Optional.of(manualWith(manualId, HelpManualStatus.FAILED)));

    adminService.remove(manualId);

    verify(repository).deleteById(manualId);
  }

  @Test
  void removeDeletesALeftoverRetiredManual() {
    UUID manualId = UUID.randomUUID();
    when(repository.findSummaryById(manualId)).thenReturn(Optional.of(manualWith(manualId, HelpManualStatus.RETIRED)));

    adminService.remove(manualId);

    verify(repository).deleteById(manualId);
  }

  @Test
  void theActiveManualCannotBeRetiredBecauseUsersWouldBeLeftWithoutHelp() {
    UUID manualId = UUID.randomUUID();
    when(repository.findSummaryById(manualId)).thenReturn(Optional.of(manualWith(manualId, HelpManualStatus.ACTIVE)));

    assertThatThrownBy(() -> adminService.remove(manualId))
        .isInstanceOf(HelpManualConflictException.class)
        .hasMessageContaining("subí un manual nuevo");
    verify(repository, never()).deleteById(manualId);
  }

  @Test
  void aManualBeingIndexedCannotBeDeleted() {
    UUID manualId = UUID.randomUUID();
    when(repository.findSummaryById(manualId)).thenReturn(Optional.of(manualWith(manualId, HelpManualStatus.INDEXING)));

    assertThatThrownBy(() -> adminService.remove(manualId))
        .isInstanceOf(HelpManualConflictException.class)
        .hasMessageContaining("se está indexando");
    verify(repository, never()).deleteById(manualId);
  }

  @Test
  void removeThrowsNotFoundExceptionWhenManualDoesNotExist() {
    UUID manualId = UUID.randomUUID();
    when(repository.findById(manualId)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> adminService.remove(manualId))
        .isInstanceOf(HelpManualNotFoundException.class)
        .hasMessageContaining(manualId.toString());
  }

  @Test
  void getForPreviewReturnsManualWithBytes() {
    UUID manualId = UUID.randomUUID();
    HelpManual manual = new HelpManual(
        manualId, HelpScope.PLATFORM, null, HelpAudience.STUDENT, 1, HelpManualStatus.ACTIVE,
        "manual.pdf", 100, 1, 1, new byte[] {1}, null, UUID.randomUUID(), Instant.now(), Instant.now(), HelpSourceFormat.PDF, null);
    when(repository.findById(manualId)).thenReturn(Optional.of(manual));

    assertThat(adminService.getForPreview(manualId)).isSameAs(manual);
  }

  @Test
  void getForPreviewFailsWhenMissing() {
    UUID manualId = UUID.randomUUID();
    when(repository.findById(manualId)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> adminService.getForPreview(manualId))
        .isInstanceOf(HelpManualNotFoundException.class);
  }
}
