package ar.edu.utn.frc.tup.piv.llm.application.skill;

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
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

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
        "request", null)).isInstanceOf(IllegalStateException.class)
        .hasMessage("SKILL_TARGET_ALREADY_EXISTS");

    verify(versions, never()).updateMetadata(anyString(), any());
    verify(versions, never()).saveVersion(any());
  }
}
