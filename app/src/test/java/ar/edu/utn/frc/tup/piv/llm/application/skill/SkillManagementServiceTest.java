package ar.edu.utn.frc.tup.piv.llm.application.skill;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.in.SkillManagementUseCase;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillVersionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillArtifact;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillMarkdownSanitizer;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillState;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillStateMachine;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SkillManagementServiceTest {
  private final SkillVersionPort versions = mock(SkillVersionPort.class);
  private final SkillManagementService service = new SkillManagementService(
      versions, new SkillMarkdownSanitizer(SkillMarkdownSanitizer.defaultPolicy(4096)));

  @BeforeEach
  void configurePersistedTransitions() {
    when(versions.transition(any())).thenAnswer(invocation -> {
      SkillVersionPort.TransitionData transition = invocation.getArgument(0);
      var current = versions.findVersion(transition.versionId()).orElseThrow();
      var updated = new ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillVersion(
          current.skillVersionId(), current.artifactId(), current.versionNumber(),
          current.contentMarkdown(), current.contentHash(), transition.target(),
          current.createdByUserId(), current.createdAt(), current.publishedAt(),
          current.sourceSkillVersionId());
      when(versions.findVersion(transition.versionId())).thenReturn(Optional.of(updated));
      return Optional.of(updated);
    });
  }

  @Test
  void createsSanitizedFirstVersionAndHash() {
    UUID artifactId = UUID.randomUUID();
    when(versions.findArtifact("review-skill")).thenReturn(Optional.empty());
    when(versions.saveArtifact(any())).thenAnswer(invocation -> invocation.getArgument(0));
    when(versions.saveVersion(any())).thenAnswer(invocation -> invocation.getArgument(0));

    var result = service.create(new SkillManagementUseCase.CreateCommand(
        "review-skill", "Review", "Description", "PRIVATE", "# Safe", UUID.randomUUID(), null));

    assertThat(result.version()).isOne();
    assertThat(result.contentHash()).hasSize(64);
    assertThat(result.artifactId()).isNotNull().isNotEqualTo(artifactId);
    verify(versions).updateMetadata("review-skill",
        new SkillVersionPort.SkillMetadata("Review", "Description", "PRIVATE"));
  }

  @Test
  void rejectsUnsafeContentBeforePersistence() {
    when(versions.findArtifact("review-skill")).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.create(new SkillManagementUseCase.CreateCommand(
        "review-skill", "Review", "", "PRIVATE", "<script>x</script>", UUID.randomUUID(), null)))
        .isInstanceOfSatisfying(
            ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillContentRejected.class,
            exception -> assertThat(exception.getMessage()).doesNotContain("script"));
  }

  @Test
  void transitionsAndRejectsUnsupportedTransition() {
    when(versions.findArtifact("review-skill")).thenReturn(Optional.empty());
    when(versions.saveArtifact(any())).thenAnswer(invocation -> invocation.getArgument(0));
    when(versions.saveVersion(any())).thenAnswer(invocation -> invocation.getArgument(0));
    var created = service.create(new SkillManagementUseCase.CreateCommand(
        "review-skill", "Review", "", "PRIVATE", "# Safe", UUID.randomUUID(), null));
    persist(created);

    var transitioned = service.transition(new SkillManagementUseCase.TransitionCommand(
        created.skillVersionId(), SkillState.UNDER_REVIEW, "security review", UUID.randomUUID()));

    assertThat(transitioned.state()).isEqualTo(SkillState.UNDER_REVIEW);
    assertThatThrownBy(() -> service.transition(new SkillManagementUseCase.TransitionCommand(
        created.skillVersionId(), SkillState.ARCHIVED, "archive", UUID.randomUUID())))
        .isInstanceOf(SkillStateMachine.SkillInvalidTransition.class);
  }

  @Test
  void updatesMetadataWithoutChangingContentVersion() {
    when(versions.findArtifact("review-skill")).thenReturn(Optional.empty());
    when(versions.saveArtifact(any())).thenAnswer(invocation -> invocation.getArgument(0));
    when(versions.saveVersion(any())).thenAnswer(invocation -> invocation.getArgument(0));
    var created = service.create(new SkillManagementUseCase.CreateCommand(
        "review-skill", "Review", "old", "PRIVATE", "# Safe", UUID.randomUUID(), null));
    persist(created);

    var updated = service.updateMetadata(new SkillManagementUseCase.UpdateMetadataCommand(
        "review-skill", "Renamed", "new", "PUBLIC", UUID.randomUUID(), "1"));

    assertThat(updated.name()).isEqualTo("Renamed");
    assertThat(updated.version()).isEqualTo(created.version());
    assertThat(updated.contentHash()).isEqualTo(created.contentHash());
  }

  @Test
  void persistsVersionedFavoriteAndRemovesIt() {
    when(versions.findArtifact("review-skill")).thenReturn(Optional.empty());
    when(versions.saveArtifact(any())).thenAnswer(invocation -> invocation.getArgument(0));
    when(versions.saveVersion(any())).thenAnswer(invocation -> invocation.getArgument(0));
    var created = service.create(new SkillManagementUseCase.CreateCommand(
        "review-skill", "Review", "", "PRIVATE", "# Safe", UUID.randomUUID(), null));
    persist(created);
    UUID userId = UUID.randomUUID();

    service.favorite(new SkillManagementUseCase.FavoriteCommand(userId, created.skillVersionId()));
    service.unfavorite(new SkillManagementUseCase.FavoriteCommand(userId, created.skillVersionId()));

    verify(versions).addFavorite(userId, created.skillVersionId(), false);
    verify(versions).removeFavorite(userId, created.skillVersionId());
  }

  @Test
  void persistsExplicitReplacementOnlyForUnsafeOldVersion() {
    when(versions.findArtifact("review-skill")).thenReturn(Optional.empty());
    when(versions.saveArtifact(any())).thenAnswer(invocation -> invocation.getArgument(0));
    when(versions.saveVersion(any())).thenAnswer(invocation -> invocation.getArgument(0));
    var first = service.create(new SkillManagementUseCase.CreateCommand(
        "review-skill", "Review", "", "PRIVATE", "# Safe", UUID.randomUUID(), null));
    persist(first);
    when(versions.findArtifact("review-skill")).thenReturn(Optional.of(
        new SkillArtifact(first.artifactId(), "review-skill", "MARKDOWN", Instant.now())));
    var second = service.createVersion(new SkillManagementUseCase.CreateVersionCommand(
        "review-skill", "# New", 2, UUID.randomUUID(), null));
    persist(second);
    service.transition(new SkillManagementUseCase.TransitionCommand(
        first.skillVersionId(), SkillState.DISABLED, "security", UUID.randomUUID()));

    UUID runId = UUID.randomUUID();
    assertThat(service.replace(new SkillManagementUseCase.ReplacementCommand(
        runId, first.skillVersionId(), second.skillVersionId(), UUID.randomUUID())))
        .extracting(SkillManagementUseCase.Result::skillVersionId)
        .isEqualTo(second.skillVersionId());
    verify(versions).saveReplacement(any());
  }

  private void persist(SkillManagementUseCase.Result result) {
    var version = new ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillVersion(
        result.skillVersionId(), result.artifactId(), result.version(), result.contentMarkdown(),
        result.contentHash(), result.state(), UUID.randomUUID(), Instant.now(), Instant.now(), null);
    when(versions.findVersion(result.skillVersionId())).thenReturn(Optional.of(version));
    when(versions.findVersion(result.skillKey(), result.version())).thenReturn(Optional.of(version));
    when(versions.findLatestVersion(result.skillKey())).thenReturn(Optional.of(version));
    when(versions.findArtifactByVersion(result.skillVersionId())).thenReturn(Optional.of(
        new SkillArtifact(result.artifactId(), result.skillKey(), "MARKDOWN", Instant.now())));
    when(versions.findMetadata(result.skillKey())).thenReturn(Optional.of(
        new SkillVersionPort.SkillMetadata(result.name(), result.description(), "PRIVATE")));
  }
}
