package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CitationCheckTest {
  private static final List<DocumentChunk> EVIDENCE =
      List.of(
          DocumentChunk.nuevo(UUID.randomUUID(), UUID.randomUUID(), "apunte-avl.pdf", 3, 0, "x"),
          DocumentChunk.nuevo(UUID.randomUUID(), UUID.randomUUID(), "guia.pdf", 7, 1, "y"));

  @Test
  void citationsThatMatchTheEvidenceAreValidIgnoringCaseAndAccents() {
    String answer =
        "Según [Fuente: \"apunte-avl.pdf\" | Página 3] y [fuente: \"GUIA.pdf\" | pagina 7], ...";

    assertThat(CitationCheck.invalidCitations(answer, EVIDENCE)).isEmpty();
  }

  @Test
  void aPageThatWasNotRetrievedIsInvalid() {
    String answer = "Como dice [Fuente: \"apunte-avl.pdf\" | Página 12], la rotación...";

    assertThat(CitationCheck.invalidCitations(answer, EVIDENCE))
        .containsExactly(new CitationCheck.Citation("apunte-avl.pdf", 12));
  }

  @Test
  void aDocumentThatWasNotRetrievedIsInvalidEvenIfThePageExists() {
    String answer = "[Fuente: \"otro-curso.pdf\" | Página 3] explica que...";

    assertThat(CitationCheck.invalidCitations(answer, EVIDENCE))
        .containsExactly(new CitationCheck.Citation("otro-curso.pdf", 3));
  }

  @Test
  void onlyTheInvalidOnesAreReportedWhenMixed() {
    String answer =
        "[Fuente: \"guia.pdf\" | Página 7] bien; [Fuente: \"guia.pdf\" | Página 8] inventada.";

    assertThat(CitationCheck.invalidCitations(answer, EVIDENCE))
        .containsExactly(new CitationCheck.Citation("guia.pdf", 8));
  }

  @Test
  void anAnswerWithoutExplicitCitationsHasNothingToCheck() {
    assertThat(CitationCheck.invalidCitations("Según el apunte, página 40, ...", EVIDENCE)).isEmpty();
    assertThat(CitationCheck.invalidCitations(null, EVIDENCE)).isEmpty();
    assertThat(CitationCheck.invalidCitations("  ", EVIDENCE)).isEmpty();
  }

  @Test
  void withoutEvidenceAnyExplicitCitationIsInvalid() {
    assertThat(CitationCheck.invalidCitations("[Fuente: \"a.pdf\" | Página 1]", List.of()))
        .hasSize(1);
  }
}
