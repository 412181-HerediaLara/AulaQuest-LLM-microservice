package ar.edu.utn.frc.tup.piv.llm.application.skill;

import static ar.edu.utn.frc.tup.piv.llm.application.service.CodedAssertions.assertCoded;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillCatalogPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillVersionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillArtifact;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillMarkdownSanitizer;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillState;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillVersion;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class SkillCloneServiceTest {
  private final SkillVersionPort versions = mock(SkillVersionPort.class);
  private final SkillCatalogPort catalog = mock(SkillCatalogPort.class);
  private final SkillCloneService service = new SkillCloneService(versions, catalog,
      new SkillMarkdownSanitizer(SkillMarkdownSanitizer.defaultPolicy(4096)));

  @Test
  void refusesAnExistingTargetBeforeChangingItsMetadata() {
    when(versions.findArtifact("owned-skill")).thenReturn(Optional.of(
        new SkillArtifact(UUID.randomUUID(), "owned-skill", "MARKDOWN", Instant.now())));

    assertThatThrownBy(() -> service.clone(UUID.randomUUID(), "owned-skill", UUID.randomUUID(),
        "request", null))
        .satisfies(error -> assertCoded(error, "LLM_SKILL_TARGET_ALREADY_EXISTS",
            HttpStatus.CONFLICT, Map.of("targetKey", "owned-skill")))
        .hasMessage("SKILL_TARGET_ALREADY_EXISTS");

    verify(versions, never()).updateMetadata(anyString(), any());
    verify(versions, never()).saveVersion(any());
  }

  @Test
  void trimsTheTargetKeyInTheAlreadyExistsParams() {
    when(versions.findArtifact("owned-skill")).thenReturn(Optional.of(
        new SkillArtifact(UUID.randomUUID(), "owned-skill", "MARKDOWN", Instant.now())));

    assertThatThrownBy(() -> service.clone(UUID.randomUUID(), " owned-skill ", UUID.randomUUID(),
        "request", null))
        .satisfies(error -> assertCoded(error, "LLM_SKILL_TARGET_ALREADY_EXISTS",
            HttpStatus.CONFLICT, Map.of("targetKey", "owned-skill")));
  }

  @Test
  void keepsTheLegacyUnprocessableStatusWhenTheSourceVersionDoesNotExist() {
    UUID sourceId = UUID.randomUUID();
    when(versions.findVersion(sourceId)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.clone(sourceId, "copy", UUID.randomUUID(), "request", null))
        .satisfies(error -> assertCoded(error, "SKILL_VERSION_NOT_FOUND",
            HttpStatus.UNPROCESSABLE_ENTITY, Map.of("skillVersionId", sourceId.toString())))
        .hasMessage("SKILL_VERSION_NOT_FOUND");
  }

  @Test
  void keepsTheLegacyUnprocessableStatusWhenTheSourceMetadataIsMissing() {
    UUID sourceId = UUID.randomUUID();
    when(versions.findVersion(sourceId)).thenReturn(Optional.of(new SkillVersion(sourceId,
        UUID.randomUUID(), 1, "x", "h", SkillState.AVAILABLE, null, Instant.now(), null, null)));
    when(versions.findVersionWithMetadata(sourceId)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.clone(sourceId, "copy", UUID.randomUUID(), "request", null))
        .satisfies(error -> assertCoded(error, "SKILL_VERSION_NOT_FOUND",
            HttpStatus.UNPROCESSABLE_ENTITY, Map.of("skillVersionId", sourceId.toString())));
  }

  @Test
  void reportsATargetTakenByAConcurrentCloneAsAlreadyExisting() {
    UUID sourceId = UUID.randomUUID();
    var source = new SkillVersion(sourceId, UUID.randomUUID(), 1, "contenido", "h",
        SkillState.AVAILABLE, null, Instant.now(), null, null);
    when(versions.findVersion(sourceId)).thenReturn(Optional.of(source));
    when(versions.findVersionWithMetadata(sourceId)).thenReturn(Optional.of(
        new SkillVersionPort.SkillVersionWithMetadata(source, "Public", "", "PUBLIC", null)));
    when(versions.saveArtifact(any())).thenReturn(
        new SkillArtifact(UUID.randomUUID(), "copy", "MARKDOWN", Instant.now()));

    assertThatThrownBy(() -> service.clone(sourceId, "copy", UUID.randomUUID(), "request", null))
        .satisfies(error -> assertCoded(error, "LLM_SKILL_TARGET_ALREADY_EXISTS",
            HttpStatus.CONFLICT, Map.of("targetKey", "copy")));
    verify(versions, never()).saveVersion(any());
  }
}
