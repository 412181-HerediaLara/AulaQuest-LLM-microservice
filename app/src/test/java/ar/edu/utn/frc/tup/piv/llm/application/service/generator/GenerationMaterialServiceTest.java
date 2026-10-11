package ar.edu.utn.frc.tup.piv.llm.application.service.generator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.GeneratorMaterialPort;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.MaterialDocument;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class GenerationMaterialServiceTest {

  @Test
  void listsTheActiveDocumentsOfTheCohort() {
    GeneratorMaterialPort port = mock(GeneratorMaterialPort.class);
    UUID cohort = UUID.randomUUID();
    var document = new MaterialDocument(UUID.randomUUID(), "apuntes.pdf", 12);
    when(port.activeDocuments(cohort)).thenReturn(List.of(document));

    assertThat(new GenerationMaterialService(port).list(cohort)).containsExactly(document);
  }
}
