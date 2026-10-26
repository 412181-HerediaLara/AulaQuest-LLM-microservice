package ar.edu.utn.frc.tup.piv.llm.application.skill;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.in.SkillManagementUseCase;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillVersionPort;
import ar.edu.utn.frc.tup.piv.llm.application.skill.SkillManagementService.SkillDependencyException;
import ar.edu.utn.frc.tup.piv.llm.application.skill.SkillManagementService.SkillForbiddenException;
import ar.edu.utn.frc.tup.piv.llm.application.skill.SkillManagementService.SkillNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.skill.SkillManagementService.SkillRequestInvalidException;
import ar.edu.utn.frc.tup.piv.llm.application.skill.SkillManagementService.SkillSemanticValidationException;
import ar.edu.utn.frc.tup.piv.llm.application.skill.SkillManagementService.SkillVersionConflictException;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillArtifact;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillMarkdownSanitizer;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillState;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillVersion;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Branch and validation coverage for the versioned skill application service. */
class SkillManagementServiceCoverageTest {
  private final UUID artifactId = UUID.randomUUID();
  private final SkillVersionPort versions = mock(SkillVersionPort.class);
  private final SkillManagementService service = new SkillManagementService(
      versions, new SkillMarkdownSanitizer(SkillMarkdownSanitizer.defaultPolicy(4096)));
  private final Map<String, SkillArtifact> artifacts = new HashMap<>();
  private final Map<UUID, SkillVersion> persistedVersions = new HashMap<>();
  private final Map<String, SkillVersionPort.SkillMetadata> metadata = new HashMap<>();

  @BeforeEach
  void configurePersistentRepositorySemantics() {
    when(versions.findArtifact(any())).thenAnswer(invocation ->
        Optional.ofNullable(artifacts.get(invocation.getArgument(0))));
    when(versions.findArtifactByVersion(any())).thenAnswer(invocation ->
        persistedVersions.values().stream()
            .filter(version -> version.skillVersionId().equals(invocation.getArgument(0)))
            .findFirst()
            .flatMap(version -> Optional.ofNullable(artifacts.values().stream()
                .filter(artifact -> artifact.artifactId().equals(version.artifactId()))
                .findFirst().orElse(null))));
    when(versions.findVersion(any(UUID.class))).thenAnswer(invocation ->
        Optional.ofNullable(persistedVersions.get(invocation.getArgument(0))));
    when(versions.findVersion(any(String.class), any(Integer.class))).thenAnswer(invocation -> {
      String key = invocation.getArgument(0);
      Integer number = invocation.getArgument(1);
      return familyVersions(key).stream()
          .filter(version -> version.versionNumber() == number)
          .findFirst();
    });
    when(versions.findVersions(any())).thenAnswer(invocation -> familyVersions(invocation.getArgument(0)));
    when(versions.findLatestVersion(any())).thenAnswer(invocation ->
        familyVersions(invocation.getArgument(0)).stream()
            .max(java.util.Comparator.comparingInt(SkillVersion::versionNumber)));
    when(versions.findMetadata(any())).thenAnswer(invocation ->
        Optional.ofNullable(metadata.get(invocation.getArgument(0))));
    when(versions.saveArtifact(any())).thenAnswer(invocation -> {
      SkillArtifact artifact = invocation.getArgument(0);
      artifacts.put(artifact.skillKey(), artifact);
      return artifact;
    });
    when(versions.saveVersion(any())).thenAnswer(invocation -> {
      SkillVersion version = invocation.getArgument(0);
      persistedVersions.put(version.skillVersionId(), version);
      return version;
    });
    when(versions.updateMetadata(any(), any())).thenAnswer(invocation -> {
      String key = invocation.getArgument(0);
      SkillVersionPort.SkillMetadata value = invocation.getArgument(1);
      metadata.put(key, value);
      return Optional.of(value);
    });
    doAnswer(invocation -> {
      SkillVersionPort.TransitionData change = invocation.getArgument(0);
      SkillVersion previous = persistedVersions.get(change.versionId());
      if (previous == null) {
        return Optional.empty();
      }
      SkillVersion transitioned = new SkillVersion(previous.skillVersionId(), previous.artifactId(),
          previous.versionNumber(), previous.contentMarkdown(), previous.contentHash(), change.target(),
          previous.createdByUserId(), previous.createdAt(), previous.publishedAt(),
          previous.sourceSkillVersionId());
      persistedVersions.put(transitioned.skillVersionId(), transitioned);
      return Optional.of(transitioned);
    }).when(versions).transition(any());
  }

  private List<SkillVersion> familyVersions(String key) {
    SkillArtifact artifact = artifacts.get(key);
    if (artifact == null) {
      return List.of();
    }
    return persistedVersions.values().stream()
        .filter(version -> version.artifactId().equals(artifact.artifactId()))
        .toList();
  }

  private SkillVersion version(UUID id, int number, SkillState state) {
    return new SkillVersion(id, artifactId, number, "# Safe", "hash-" + number, state,
        UUID.randomUUID(), Instant.EPOCH, Instant.EPOCH, null);
  }

  private SkillManagementUseCase.Result create(String key, String name) {
    return service.create(new SkillManagementUseCase.CreateCommand(
        key, name, "desc", "PUBLIC", "# Safe", UUID.randomUUID(), null));
  }

  @Test
  void createRejectsDuplicateArtifactKey() {
    when(versions.findArtifact("dup")).thenReturn(Optional.of(
        new SkillArtifact(artifactId, "dup", "MARKDOWN", Instant.EPOCH)));

    assertThatThrownBy(() -> service.create(new SkillManagementUseCase.CreateCommand(
        "dup", "Dup", "d", "PUBLIC", "# Safe", UUID.randomUUID(), null)))
        .isInstanceOf(SkillVersionConflictException.class)
        .hasMessageContaining("ya existe");
    verify(versions, never()).saveArtifact(any());
  }

  @Test
  void createDerivesKeyFromNameWhenBlankAndValidatesPayload() {
    var created = service.create(new SkillManagementUseCase.CreateCommand(
        null, "My Skill Name!", "d", "PUBLIC", "# Safe", UUID.randomUUID(), null));
    assertThat(created.skillKey()).isEqualTo("my-skill-name");

    assertThatThrownBy(() -> service.create(null))
        .isInstanceOf(SkillRequestInvalidException.class);
    assertThatThrownBy(() -> service.create(new SkillManagementUseCase.CreateCommand(
        "k", "  ", "d", "PUBLIC", "# Safe", UUID.randomUUID(), null)))
        .isInstanceOf(SkillRequestInvalidException.class);
    assertThatThrownBy(() -> service.create(new SkillManagementUseCase.CreateCommand(
        "k", "n", "d", "PUBLIC", "  ", UUID.randomUUID(), null)))
        .isInstanceOf(SkillRequestInvalidException.class);
  }

  @Test
  void createDerivedKeyStripsAccentsAndSuffixesDuplicates() {
    when(versions.findArtifact("tutoria-socratica")).thenReturn(Optional.of(
        new SkillArtifact(artifactId, "tutoria-socratica", "MARKDOWN", Instant.EPOCH)));

    var created = service.create(new SkillManagementUseCase.CreateCommand(
        null, "Tutoría Socrática", "d", "PUBLIC", "# Safe", UUID.randomUUID(), null));

    assertThat(created.skillKey()).isEqualTo("tutoria-socratica-2");
  }

  @Test
  void createDerivedKeyHandlesSymbolOnlyAndLongNames() {
    var symbols = service.create(new SkillManagementUseCase.CreateCommand(
        null, "¡¡¡", "d", "PUBLIC", "# Safe", UUID.randomUUID(), null));
    var longName = service.create(new SkillManagementUseCase.CreateCommand(
        null, "a".repeat(100), "d", "PUBLIC", "# Safe", UUID.randomUUID(), null));

    assertThat(symbols.skillKey()).isEqualTo("skill");
    assertThat(longName.skillKey()).hasSizeLessThanOrEqualTo(56);
  }

  @Test
  void createDerivedKeyConflictsWhenAllSuffixesAreTaken() {
    when(versions.findArtifact(any())).thenReturn(Optional.of(
        new SkillArtifact(artifactId, "x", "MARKDOWN", Instant.EPOCH)));

    assertThatThrownBy(() -> service.create(new SkillManagementUseCase.CreateCommand(
        null, "Full", "d", "PUBLIC", "# Safe", UUID.randomUUID(), null)))
        .isInstanceOf(SkillVersionConflictException.class);
  }

  @Test
  void createVersionValidatesCommandShape() {
    assertThatThrownBy(() -> service.createVersion(null))
        .isInstanceOf(SkillRequestInvalidException.class);
    assertThatThrownBy(() -> service.createVersion(new SkillManagementUseCase.CreateVersionCommand(
        " ", "# New", 2, UUID.randomUUID(), null)))
        .isInstanceOf(SkillRequestInvalidException.class);
    assertThatThrownBy(() -> service.createVersion(new SkillManagementUseCase.CreateVersionCommand(
        "review-skill", " ", 2, UUID.randomUUID(), null)))
        .isInstanceOf(SkillRequestInvalidException.class);
  }

  @Test
  void createVersionRequiresKnownArtifact() {
    when(versions.findArtifact("ghost")).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.createVersion(new SkillManagementUseCase.CreateVersionCommand(
        "ghost", "# New", null, UUID.randomUUID(), null)))
        .isInstanceOf(SkillNotFoundException.class);
  }

  @Test
  void createVersionRejectsStaleNumberAgainstPersistedState() {
    create("review-skill", "Review");

    assertThatThrownBy(() -> service.createVersion(new SkillManagementUseCase.CreateVersionCommand(
        "review-skill", "# New", 1, UUID.randomUUID(), null)))
        .isInstanceOf(SkillVersionConflictException.class)
        .hasMessageContaining("ya existe");
  }

  @Test
  void createVersionContinuesFromLatestPersistedVersion() {
    when(versions.findArtifact("review-skill")).thenReturn(Optional.of(
        new SkillArtifact(artifactId, "review-skill", "MARKDOWN", Instant.EPOCH)));
    when(versions.findLatestVersion("review-skill")).thenReturn(Optional.of(
        version(UUID.randomUUID(), 5, SkillState.AVAILABLE)));

    var created = service.createVersion(new SkillManagementUseCase.CreateVersionCommand(
        "review-skill", "# New", null, UUID.randomUUID(), UUID.randomUUID()));

    assertThat(created.version()).isEqualTo(6);
    assertThat(created.name()).isEqualTo("review-skill");
    assertThat(created.description()).isEmpty();
  }

  @Test
  void createVersionReusesPreviousMetadata() {
    var first = create("review-skill", "Review");
    when(versions.findArtifact("review-skill")).thenReturn(Optional.of(
        new SkillArtifact(first.artifactId(), "review-skill", "MARKDOWN", Instant.EPOCH)));

    var second = service.createVersion(new SkillManagementUseCase.CreateVersionCommand(
        "review-skill", "# New", null, UUID.randomUUID(), null));

    assertThat(second.version()).isEqualTo(2);
    assertThat(second.name()).isEqualTo("Review");
    assertThat(second.description()).isEqualTo("desc");
  }

  @Test
  void updateMetadataValidatesShapeMissingAndStaleVersion() {
    assertThatThrownBy(() -> service.updateMetadata(null))
        .isInstanceOf(SkillRequestInvalidException.class);
    assertThatThrownBy(() -> service.updateMetadata(new SkillManagementUseCase.UpdateMetadataCommand(
        "  ", "N", "D", "PUBLIC", UUID.randomUUID(), null)))
        .isInstanceOf(SkillRequestInvalidException.class);
    assertThatThrownBy(() -> service.updateMetadata(new SkillManagementUseCase.UpdateMetadataCommand(
        "ghost", "N", "D", "PUBLIC", UUID.randomUUID(), null)))
        .isInstanceOf(SkillNotFoundException.class);

    create("review-skill", "Review");
    assertThatThrownBy(() -> service.updateMetadata(new SkillManagementUseCase.UpdateMetadataCommand(
        "review-skill", "N", "D", "PUBLIC", UUID.randomUUID(), "99")))
        .isInstanceOf(SkillVersionConflictException.class)
        .hasMessageContaining("metadata");
  }

  @Test
  void updateMetadataFallsBackToPersistedVersionAndDefaultsVisibility() {
    when(versions.findLatestVersion("fresh")).thenReturn(Optional.of(
        version(UUID.randomUUID(), 1, SkillState.AVAILABLE)));
    when(versions.findMetadata("fresh")).thenReturn(Optional.of(
        new SkillVersionPort.SkillMetadata("Persisted", "desc", "PUBLIC")));

    var updated = service.updateMetadata(new SkillManagementUseCase.UpdateMetadataCommand(
        "fresh", null, null, null, UUID.randomUUID(), null));

    assertThat(updated.name()).isEqualTo("Persisted");
    assertThat(updated.description()).isEqualTo("desc");
    verify(versions).updateMetadata(eq("fresh"), any());
  }

  @Test
  void transitionValidatesCommandAndAcceptsTransitionedVersion() {
    assertThatThrownBy(() -> service.transition(null))
        .isInstanceOf(SkillRequestInvalidException.class);
    assertThatThrownBy(() -> service.transition(new SkillManagementUseCase.TransitionCommand(
        null, SkillState.UNDER_REVIEW, "r", UUID.randomUUID())))
        .isInstanceOf(SkillRequestInvalidException.class);
    assertThatThrownBy(() -> service.transition(new SkillManagementUseCase.TransitionCommand(
        UUID.randomUUID(), null, "r", UUID.randomUUID())))
        .isInstanceOf(SkillRequestInvalidException.class);

    var created = create("review-skill", "Review");
    var transitioned = service.transition(new SkillManagementUseCase.TransitionCommand(
        created.skillVersionId(), SkillState.UNDER_REVIEW, "security review", UUID.randomUUID()));

    assertThat(transitioned.state()).isEqualTo(SkillState.UNDER_REVIEW);
    assertThat(transitioned.skillVersionId()).isEqualTo(created.skillVersionId());
  }

  @Test
  void contentRejectsNullAndResolvesFromPortWhenNotInMemory() {
    assertThatThrownBy(() -> service.content(null))
        .isInstanceOf(SkillNotFoundException.class);

    UUID known = UUID.randomUUID();
    when(versions.findVersion(known)).thenReturn(Optional.of(
        version(known, 1, SkillState.AVAILABLE)));
    when(versions.findArtifactByVersion(known)).thenReturn(Optional.of(
        new SkillArtifact(artifactId, "version-key", "MARKDOWN", Instant.EPOCH)));
    when(versions.findMetadata("version-key")).thenReturn(Optional.of(
        new SkillVersionPort.SkillMetadata("Meta", "Desc", "PUBLIC")));

    assertThat(service.content(known).name()).isEqualTo("Meta");

    UUID orphan = UUID.randomUUID();
    when(versions.findVersion(orphan)).thenReturn(Optional.of(
        version(orphan, 3, SkillState.AVAILABLE)));
    assertThat(service.content(orphan).name()).isEqualTo("version-" + orphan);

    UUID missing = UUID.randomUUID();
    when(versions.findVersion(missing)).thenReturn(Optional.empty());
    assertThatThrownBy(() -> service.content(missing))
        .isInstanceOf(SkillNotFoundException.class);
  }

  @Test
  void attachValidatesCommandAndPersistsAvailableVersions() {
    assertThatThrownBy(() -> service.attach(null))
        .isInstanceOf(SkillRequestInvalidException.class);
    assertThatThrownBy(() -> service.attach(new SkillManagementUseCase.AttachmentCommand(
        null, null, List.of(UUID.randomUUID()), UUID.randomUUID())))
        .isInstanceOf(SkillRequestInvalidException.class);
    assertThatThrownBy(() -> service.attach(new SkillManagementUseCase.AttachmentCommand(
        UUID.randomUUID(), null, null, UUID.randomUUID())))
        .isInstanceOf(SkillRequestInvalidException.class);
    assertThatThrownBy(() -> service.attach(new SkillManagementUseCase.AttachmentCommand(
        UUID.randomUUID(), null, List.of(), UUID.randomUUID())))
        .isInstanceOf(SkillRequestInvalidException.class);

    var first = create("review-skill", "Review");
    when(versions.findArtifact("review-skill")).thenReturn(Optional.of(
        new SkillArtifact(first.artifactId(), "review-skill", "MARKDOWN", Instant.EPOCH)));
    var second = service.createVersion(new SkillManagementUseCase.CreateVersionCommand(
        "review-skill", "# New", null, UUID.randomUUID(), null));

    var attached = service.attach(new SkillManagementUseCase.AttachmentCommand(
        UUID.randomUUID(), UUID.randomUUID(),
        List.of(first.skillVersionId(), second.skillVersionId()), UUID.randomUUID()));

    assertThat(attached).extracting(SkillManagementUseCase.Result::skillVersionId)
        .containsExactly(first.skillVersionId(), second.skillVersionId());
    verify(versions, org.mockito.Mockito.times(2)).saveAttachment(any());
  }

  @Test
  void attachRejectsVersionThatIsNotAttachable() {
    var created = create("review-skill", "Review");
    service.transition(new SkillManagementUseCase.TransitionCommand(
        created.skillVersionId(), SkillState.DISABLED, "security", UUID.randomUUID()));

    assertThatThrownBy(() -> service.attach(new SkillManagementUseCase.AttachmentCommand(
        UUID.randomUUID(), null, List.of(created.skillVersionId()), UUID.randomUUID())))
        .isInstanceOf(SkillSemanticValidationException.class);
    verify(versions, never()).saveAttachment(any());
  }

  @Test
  void versionsListsPersistedOrderedByNumber() {
    UUID persistedId = UUID.randomUUID();
    var created = create("review-skill", "Review");
    versions.saveVersion(new SkillVersion(persistedId, created.artifactId(), 2, "# Safe",
        "hash-2", SkillState.ARCHIVED, UUID.randomUUID(), Instant.EPOCH, Instant.EPOCH, null));

    var all = service.versions("review-skill");

    assertThat(all).extracting(SkillManagementUseCase.Result::version).containsExactly(1, 2);
    assertThat(all).extracting(SkillManagementUseCase.Result::skillVersionId)
        .containsExactly(created.skillVersionId(), persistedId);

    when(versions.findVersions("other")).thenReturn(List.of(
        version(UUID.randomUUID(), 4, SkillState.AVAILABLE)));
    assertThat(service.versions("other")).hasSize(1);
  }

  @Test
  void favoriteSupportsTracingAndRejectsUnusableState() {
    var created = create("review-skill", "Review");
    UUID userId = UUID.randomUUID();
    service.favorite(new SkillManagementUseCase.FavoriteCommand(
        userId, created.skillVersionId(), "req-1", "00-trace"));
    verify(versions).addFavorite(userId, created.skillVersionId(), false, "req-1", "00-trace");

    service.transition(new SkillManagementUseCase.TransitionCommand(
        created.skillVersionId(), SkillState.DISABLED, "security", UUID.randomUUID()));
    assertThatThrownBy(() -> service.favorite(new SkillManagementUseCase.FavoriteCommand(
        userId, created.skillVersionId())))
        .isInstanceOf(SkillVersionConflictException.class);
  }

  @Test
  void favoriteValidatesUserAndVersion() {
    assertThatThrownBy(() -> service.favorite(null))
        .isInstanceOf(SkillRequestInvalidException.class);
    assertThatThrownBy(() -> service.favorite(new SkillManagementUseCase.FavoriteCommand(
        null, UUID.randomUUID())))
        .isInstanceOf(SkillRequestInvalidException.class);
    assertThatThrownBy(() -> service.favorite(new SkillManagementUseCase.FavoriteCommand(
        UUID.randomUUID(), null)))
        .isInstanceOf(SkillRequestInvalidException.class);
  }

  @Test
  void migrateFavoriteValidatesAndMovesExactVersion() {
    assertThatThrownBy(() -> service.migrateFavorite(null))
        .isInstanceOf(SkillRequestInvalidException.class);
    assertThatThrownBy(() -> service.migrateFavorite(
        new SkillManagementUseCase.FavoriteMigrationCommand(" ", UUID.randomUUID(),
            UUID.randomUUID(), UUID.randomUUID())))
        .isInstanceOf(SkillRequestInvalidException.class);

    var from = create("review-skill", "Review");
    when(versions.findArtifact("review-skill")).thenReturn(Optional.of(
        new SkillArtifact(from.artifactId(), "review-skill", "MARKDOWN", Instant.EPOCH)));
    var to = service.createVersion(new SkillManagementUseCase.CreateVersionCommand(
        "review-skill", "# New", null, UUID.randomUUID(), null));
    UUID userId = UUID.randomUUID();

    service.migrateFavorite(new SkillManagementUseCase.FavoriteMigrationCommand(
        "review-skill", userId, from.skillVersionId(), to.skillVersionId()));

    verify(versions).removeFavorite(userId, from.skillVersionId());
    verify(versions).addFavorite(userId, to.skillVersionId(), true);
  }

  @Test
  void migrateFavoriteRejectsIncompatibleFamilies() {
    var from = create("review-skill", "Review");
    UUID userId = UUID.randomUUID();

    assertThatThrownBy(() -> service.migrateFavorite(
        new SkillManagementUseCase.FavoriteMigrationCommand("other-key", userId,
            from.skillVersionId(), from.skillVersionId())))
        .isInstanceOf(SkillVersionConflictException.class)
        .hasMessageContaining("favorito");
  }

  @Test
  void replaceRequiresCompleteCommand() {
    assertThatThrownBy(() -> service.replace(null))
        .isInstanceOf(SkillRequestInvalidException.class);
    assertThatThrownBy(() -> service.replace(new SkillManagementUseCase.ReplacementCommand(
        UUID.randomUUID(), null, UUID.randomUUID(), UUID.randomUUID())))
        .isInstanceOf(SkillRequestInvalidException.class);
  }

  @Test
  void replaceRejectsVersionThatIsStillUsable() {
    var oldVersion = create("review-skill", "Review");
    when(versions.findArtifact("review-skill")).thenReturn(Optional.of(
        new SkillArtifact(oldVersion.artifactId(), "review-skill", "MARKDOWN", Instant.EPOCH)));
    var replacement = service.createVersion(new SkillManagementUseCase.CreateVersionCommand(
        "review-skill", "# New", null, UUID.randomUUID(), null));

    assertThatThrownBy(() -> service.replace(new SkillManagementUseCase.ReplacementCommand(
        UUID.randomUUID(), oldVersion.skillVersionId(), replacement.skillVersionId(),
        UUID.randomUUID())))
        .isInstanceOf(SkillSemanticValidationException.class);
    verify(versions, never()).saveReplacement(any());
  }

  @Test
  void errorsExposeStableMessagesAndCauses() {
    Throwable cause = new IllegalStateException("root");
    assertThat(new SkillRequestInvalidException("invalid", cause)).hasMessage("invalid")
        .hasCause(cause);
    assertThat(new SkillVersionConflictException("conflict")).hasMessage("conflict");
    assertThat(new SkillNotFoundException("SKILL_NOT_FOUND")).hasMessage("SKILL_NOT_FOUND");
    assertThat(new SkillSemanticValidationException("semantic")).hasMessage("semantic");
    assertThat(new SkillDependencyException("dependency")).hasMessage("dependency");
    assertThat(new SkillDependencyException("dependency", cause)).hasCause(cause);
    assertThat(new SkillForbiddenException("forbidden")).hasMessage("forbidden");
    assertThat(new SkillForbiddenException("forbidden", cause)).hasCause(cause);
  }
}
