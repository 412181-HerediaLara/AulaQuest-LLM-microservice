package ar.edu.utn.frc.tup.piv.llm.application.service.generator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.GeneratorMaterialPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.PublicMaterialService;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.MaterialDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.SourceFragment;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** El generador no ofrece, acepta ni lee documentos de secciones cerradas. */
class SectionAvailabilityGeneratorMaterialTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final MaterialDocument OPEN = new MaterialDocument(UUID.randomUUID(), "abierto.pdf", 5);
  private static final MaterialDocument CLOSED = new MaterialDocument(UUID.randomUUID(), "cerrado.pdf", 5);

  private final GeneratorMaterialPort delegate = mock(GeneratorMaterialPort.class);
  private final PublicMaterialService availability = mock(PublicMaterialService.class);
  private final SectionAvailabilityGeneratorMaterial material =
      new SectionAvailabilityGeneratorMaterial(delegate, availability);

  SectionAvailabilityGeneratorMaterialTest() {
    when(availability.closedDocumentsFor(COURSE)).thenReturn(Set.of(CLOSED.id()));
  }

  @Test
  void aClosedDocumentIsNotOffered() {
    when(delegate.activeDocuments(COURSE)).thenReturn(List.of(OPEN, CLOSED));

    assertThat(material.activeDocuments(COURSE)).containsExactly(OPEN);
  }

  @Test
  void aClosedDocumentIsNotAcceptedWhenRequested() {
    List<UUID> requested = List.of(OPEN.id(), CLOSED.id());
    when(delegate.activeDocuments(COURSE, requested)).thenReturn(List.of(OPEN, CLOSED));

    assertThat(material.activeDocuments(COURSE, requested)).containsExactly(OPEN);
  }

  @Test
  void aClosedDocumentContributesNoFragments() {
    assertThat(material.fragments(COURSE, CLOSED.id(), 1, 5)).isEmpty();

    verify(delegate, never()).fragments(COURSE, CLOSED.id(), 1, 5);
  }

  @Test
  void anOpenDocumentKeepsItsFragments() {
    var fragment = new SourceFragment(UUID.randomUUID(), OPEN.id(), "abierto.pdf", 1, 0, "texto");
    when(delegate.fragments(COURSE, OPEN.id(), 1, 5)).thenReturn(List.of(fragment));

    assertThat(material.fragments(COURSE, OPEN.id(), 1, 5)).containsExactly(fragment);
  }

  @Test
  void theUsedFragmentsAreNotFiltered() {
    Set<UUID> used = Set.of(UUID.randomUUID());
    when(delegate.usedFragmentIds(COURSE)).thenReturn(used);

    assertThat(material.usedFragmentIds(COURSE)).isEqualTo(used);
  }
}
