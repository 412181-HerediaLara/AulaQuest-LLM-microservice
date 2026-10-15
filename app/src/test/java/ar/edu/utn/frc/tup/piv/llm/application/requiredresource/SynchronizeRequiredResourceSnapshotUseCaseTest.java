package ar.edu.utn.frc.tup.piv.llm.application.requiredresource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.requiredresource.RequiredResourceTestSupport.InMemoryRegistry;
import ar.edu.utn.frc.tup.piv.llm.application.requiredresource.SynchronizeRequiredResourceSnapshotUseCase.SyncCommand;
import ar.edu.utn.frc.tup.piv.llm.application.requiredresource.SynchronizeRequiredResourceSnapshotUseCase.SyncInvalidException;
import ar.edu.utn.frc.tup.piv.llm.application.requiredresource.SynchronizeRequiredResourceSnapshotUseCase.SyncItem;
import ar.edu.utn.frc.tup.piv.llm.application.requiredresource.SynchronizeRequiredResourceSnapshotUseCase.VersionConflictException;
import ar.edu.utn.frc.tup.piv.llm.domain.requiredresource.RequiredResource.ResourceType;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SynchronizeRequiredResourceSnapshotUseCaseTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID CHALLENGE = UUID.randomUUID();
  private InMemoryRegistry registry;
  private SynchronizeRequiredResourceSnapshotUseCase useCase;

  @BeforeEach
  void setUp() {
    registry = new InMemoryRegistry();
    useCase = new SynchronizeRequiredResourceSnapshotUseCase(registry);
  }

  @Test
  void appliesItemsUpsertOnlyAndSavesBatch() {
    var command = command(1, List.of(
        item(ResourceType.COURSE, COURSE, 1, true, true),
        item(ResourceType.CHALLENGE, CHALLENGE, 1, true, true)));

    int applied = useCase.execute(command);

    assertThat(applied).isEqualTo(2);
    assertThat(registry.resources).hasSize(2);
    assertThat(registry.syncBatches).isEqualTo(1);
  }

  @Test
  void repeatedSnapshotIsIdempotentAndKeepsAbsentRows() {
    var firstLoad = command(1, List.of(item(ResourceType.CHALLENGE, CHALLENGE, 1, true, true)));
    useCase.execute(firstLoad);

    var repeated = useCase.execute(firstLoad);
    assertThat(repeated).isZero();
    assertThat(registry.resources).hasSize(1);

    var secondLoad = command(2, List.of(item(ResourceType.CHALLENGE, CHALLENGE, 2, true, true)));
    useCase.execute(secondLoad);
    assertThat(registry.resources).hasSize(1);
    assertThat(registry.resources.values().iterator().next().sourceVersion()).isEqualTo(2);
  }

  @Test
  void sameVersionDivergentPayloadThrowsConflict() {
    useCase.execute(command(1, List.of(item(ResourceType.CHALLENGE, CHALLENGE, 1, true, true))));

    var conflicting = command(1, List.of(item(ResourceType.CHALLENGE, CHALLENGE, 1, false, true)));
    assertThatThrownBy(() -> useCase.execute(conflicting))
        .isInstanceOf(VersionConflictException.class);
    assertThat(registry.resources.values().iterator().next().sourceActive()).isTrue();
  }

  @Test
  void rejectsInvalidCommandAndItemsWithoutPartialEffects() {
    assertThatThrownBy(() -> useCase.execute(null)).isInstanceOf(SyncInvalidException.class);
    assertThatThrownBy(() -> useCase.execute(new SyncCommand(null, 1, List.of(), "r", "t")))
        .isInstanceOf(SyncInvalidException.class);
    assertThatThrownBy(() -> useCase.execute(
        command(1, List.of(item(ResourceType.CHALLENGE, CHALLENGE, 0, true, true)))))
        .isInstanceOf(SyncInvalidException.class);
    assertThat(registry.resources).isEmpty();
  }

  private static SyncCommand command(long version, List<SyncItem> items) {
    return new SyncCommand(UUID.randomUUID(), version, items, "req-1", "trace-1");
  }

  private static SyncItem item(
      ResourceType type, UUID resourceId, long sourceVersion, boolean active, boolean requires) {
    return new SyncItem(type, resourceId, COURSE, active, requires, sourceVersion);
  }
}
