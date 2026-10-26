package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** LLM-EP09-H10 (T11): síntesis extractiva del modo SIN IA. */
class ExtractiveAnswerSynthesizerTest {

  private final UUID cohort = UUID.randomUUID();
  private final UUID documentId = UUID.randomUUID();

  private DocumentChunk chunk(String documentName, int page, String content) {
    return DocumentChunk.nuevo(cohort, documentId, documentName, page, 0, content);
  }

  @Test
  void buildsACitedAnswerFromTheEvidence() {
    String answer =
        ExtractiveAnswerSynthesizer.synthesize(
            List.of(
                chunk("apunte.pdf", 3, "El árbol AVL se balancea con rotaciones."),
                chunk("clase.pdf", 7, "Una rotación doble corrige el desbalance.")));

    assertThat(answer).startsWith("Según el material seleccionado:");
    assertThat(answer)
        .contains("El árbol AVL se balancea con rotaciones.")
        .contains("apunte.pdf · pág. 3")
        .contains("Una rotación doble corrige el desbalance.")
        .contains("clase.pdf · pág. 7");
  }

  @Test
  void usesAFallbackNameWhenTheDocumentIsUnknown() {
    String answer = ExtractiveAnswerSynthesizer.synthesize(List.of(chunk(null, 1, "texto")));

    assertThat(answer).contains("Documento · pág. 1");
  }

  @Test
  void capsTheNumberOfCitedSnippets() {
    List<DocumentChunk> evidence = new ArrayList<>();
    for (int i = 0; i < 6; i++) {
      evidence.add(chunk("doc.pdf", i, "fragmento " + i));
    }

    String answer = ExtractiveAnswerSynthesizer.synthesize(evidence);

    assertThat(answer).contains("fragmento 0", "fragmento 3").doesNotContain("fragmento 4");
  }

  @Test
  void truncatesLongSnippets() {
    String longText = "palabra ".repeat(60);

    String answer = ExtractiveAnswerSynthesizer.synthesize(List.of(chunk("doc.pdf", 1, longText)));

    assertThat(answer).contains("...").hasSizeLessThan(longText.length() + 60);
  }

  @Test
  void returnsEmptyForNoEvidence() {
    assertThat(ExtractiveAnswerSynthesizer.synthesize(List.of())).isEmpty();
    assertThat(ExtractiveAnswerSynthesizer.synthesize(null)).isEmpty();
  }
}
