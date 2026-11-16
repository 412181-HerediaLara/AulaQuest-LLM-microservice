package ar.edu.utn.frc.tup.piv.llm.application.skill;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.EvaluatorSkillDirective;
import ar.edu.utn.frc.tup.piv.llm.application.port.in.SkillManagementUseCase;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorSkillDirectivePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillCatalogPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillVersionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillArtifact;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillMarkdownSanitizer;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillPromptSection;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillState;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillVersion;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Los topes se aplican en cada camino de carga: alta, nueva versión, adjunto al curso y clon. */
class SkillManagementLimitWiringTest {
  private final SkillVersionPort versions = mock(SkillVersionPort.class);
  private final EvaluatorSkillDirectivePort directives = mock(EvaluatorSkillDirectivePort.class);
  private final SkillMarkdownSanitizer sanitizer =
      new SkillMarkdownSanitizer(SkillMarkdownSanitizer.defaultPolicy(4096));
  private final UUID actor = UUID.randomUUID();
  private final UUID course = UUID.randomUUID();

  private SkillManagementService service(SkillContextLimits limits) {
    return new SkillManagementService(versions, sanitizer, limits, directives);
  }

  private SkillVersion storedVersion(UUID id, UUID artifactId, String markdown) {
    return new SkillVersion(id, artifactId, 1, markdown, "0".repeat(64), SkillState.AVAILABLE,
        actor, Instant.now(), Instant.now(), null);
  }

  @Test
  void createRejectsASkillLongerThanThePerSkillLimitBeforeSaving() {
    var command = new SkillManagementUseCase.CreateCommand(
        "larga", "Larga", "d", "PRIVATE", "x".repeat(11), actor, null);

    assertThatThrownBy(() -> service(new SkillContextLimits(10, 100_000)).create(command))
        .isInstanceOf(SkillContextLimitException.class)
        .hasMessage("La skill Larga tiene 11 caracteres; el máximo es 10");
    verify(versions, never()).saveVersion(any());
  }

  @Test
  void createVersionRejectsALongSkillUsingItsName() {
    UUID artifactId = UUID.randomUUID();
    when(versions.findArtifact("larga")).thenReturn(Optional.of(
        new SkillArtifact(artifactId, "larga", "MARKDOWN", Instant.now())));
    when(versions.findMetadata("larga")).thenReturn(Optional.of(
        new SkillVersionPort.SkillMetadata("Larga", "d", "PRIVATE")));
    var command = new SkillManagementUseCase.CreateVersionCommand(
        "larga", "x".repeat(11), null, actor, null);

    assertThatThrownBy(() -> service(new SkillContextLimits(10, 100_000)).createVersion(command))
        .isInstanceOf(SkillContextLimitException.class)
        .hasMessage("La skill Larga tiene 11 caracteres; el máximo es 10");
    verify(versions, never()).saveVersion(any());
  }

  @Test
  void attachingToTheCourseRejectsWhenTheSectionWouldExceedTheTotal() {
    UUID versionId = UUID.randomUUID();
    UUID artifactId = UUID.randomUUID();
    when(directives.findActiveDirectives(course))
        .thenReturn(List.of(new EvaluatorSkillDirective("activa", "Activa", "xxx")));
    when(versions.findVersion(versionId)).thenReturn(Optional.of(
        storedVersion(versionId, artifactId, "yyy")));
    when(versions.findArtifactByVersion(versionId)).thenReturn(Optional.of(
        new SkillArtifact(artifactId, "nueva", "MARKDOWN", Instant.now())));
    when(versions.findMetadata("nueva")).thenReturn(Optional.of(
        new SkillVersionPort.SkillMetadata("Nueva", "d", "PRIVATE")));
    int total = SkillPromptSection.sectionChars(
        List.of(new SkillPromptSection.Entry("Activa", "xxx")));

    var command = new SkillManagementUseCase.AttachmentCommand(course, null, List.of(versionId), actor);
    assertThatThrownBy(() -> service(new SkillContextLimits(4000, total)).attach(command))
        .isInstanceOf(SkillContextLimitException.class)
        .hasMessageStartingWith("Las skills del curso ocupan ");
    verify(versions, never()).saveAttachment(any());
  }

  @Test
  void attachingToAChallengeIsNotMeasuredAgainstTheCourseSection() {
    UUID versionId = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    UUID artifactId = UUID.randomUUID();
    when(versions.findVersion(versionId)).thenReturn(Optional.of(
        storedVersion(versionId, artifactId, "yyy")));
    when(versions.findArtifactByVersion(versionId)).thenReturn(Optional.of(
        new SkillArtifact(artifactId, "nueva", "MARKDOWN", Instant.now())));

    var command = new SkillManagementUseCase.AttachmentCommand(course, challenge, List.of(versionId), actor);
    service(new SkillContextLimits(4000, 1)).attach(command);

    verify(directives, never()).findActiveDirectives(any());
    verify(versions).saveAttachment(any());
  }

  @Test
  void cloningRejectsASourceThatDoesNotFitThePerSkillLimit() {
    UUID sourceId = UUID.randomUUID();
    SkillVersion source = storedVersion(sourceId, UUID.randomUUID(), "x".repeat(4001));
    when(versions.findVersion(sourceId)).thenReturn(Optional.of(source));
    when(versions.findVersionWithMetadata(sourceId)).thenReturn(Optional.of(
        new SkillVersionPort.SkillVersionWithMetadata(source, "Origen", "d", "PUBLIC", null)));
    SkillCloneService clone = new SkillCloneService(versions, mock(SkillCatalogPort.class), sanitizer);

    assertThatThrownBy(() -> clone.clone(sourceId, "copia", actor, null, null))
        .isInstanceOf(SkillContextLimitException.class)
        .hasMessage("La skill copia tiene 4001 caracteres; el máximo es 4000");
    verify(versions, never()).saveVersion(any());
  }
}
