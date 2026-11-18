package ar.edu.utn.frc.tup.piv.llm.domain.notebook;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/** Un resumen del agente sabe su título y arma la nota que se guarda: el
 * texto tal cual y, al final, sus fuentes sin repetir. */
class NotebookSummaryTest {

  @Test
  void theTitleIsTheFirstMarkdownHeading() {
    assertThat(NotebookSummary.title("Claro.\n## Microservicios\nUn microservicio es…")).isEqualTo("Microservicios");
    assertThat(NotebookSummary.title("# TCP/IP\ntexto")).isEqualTo("TCP-IP");
  }

  @Test
  void withoutAHeadingTheTitleIsTheFirstLineAndWithoutTextItIsTheDefault() {
    assertThat(NotebookSummary.title("\n  Pilas y colas  \nUna pila…")).isEqualTo("Pilas y colas");
    assertThat(NotebookSummary.title("##   ")).isEqualTo(NotebookSummary.DEFAULT_TITLE);
    assertThat(NotebookSummary.title(null)).isEqualTo(NotebookSummary.DEFAULT_TITLE);
  }

  @Test
  void aLongTitleIsCut() {
    assertThat(NotebookSummary.title("## " + "a".repeat(200))).hasSize(NotebookSummary.MAX_TITLE_CHARS);
  }

  @Test
  void theNoteKeepsTheTextAndListsItsSourcesOnce() {
    var cited = List.of(new NotebookSummary.Cited("apunte.pdf", 4), new NotebookSummary.Cited("apunte.pdf", 4),
        new NotebookSummary.Cited("mi-nota", 0));

    assertThat(NotebookSummary.noteBody("  ## Pilas\nTexto.  ", cited))
        .isEqualTo("## Pilas\nTexto.\n\n---\nFuentes: apunte.pdf (p. 4); mi-nota");
    assertThat(NotebookSummary.noteBody("## Pilas\nTexto.", List.of())).isEqualTo("## Pilas\nTexto.");
  }

  @Test
  void onlyTheSummaryKindIsASummary() {
    assertThat(NotebookSummary.isSummary("summary")).isTrue();
    assertThat(NotebookSummary.isSummary("SUMMARY")).isTrue();
    assertThat(NotebookSummary.isSummary("material")).isFalse();
    assertThat(NotebookSummary.isSummary(null)).isFalse();
  }
}
