package ar.edu.utn.frc.tup.piv.llm.domain.notebook;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.TextChunker;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** El texto de una fuente se arma con sus fragmentos sin repetir el tramo que
 * comparten por el solapamiento, página por página. */
class NotebookTextJoinerTest {
  private static final int OVERLAP = 200;

  @Test
  void theFragmentsOfTheChunkerGiveBackTheTextOfThePage() {
    var text = new StringBuilder();
    for (int i = 0; i < 60; i++) {
      text.append("La oración número ").append(i).append(" habla de pilas y colas. ");
    }
    var chunker = new TextChunker(500, OVERLAP, 50);
    var chunks = chunker.createChunks(UUID.randomUUID(), UUID.randomUUID(), "a.txt",
        List.of(new ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedPage(1, text.toString())));
    var fragments = new ArrayList<NotebookPageText>();
    chunks.forEach(c -> fragments.add(new NotebookPageText(c.pageNumber(), c.contentText())));

    var pages = NotebookTextJoiner.join(fragments, chunker.chunkOverlap());

    assertThat(fragments).hasSizeGreaterThan(2);
    assertThat(pages).containsExactly(new NotebookPageText(1, text.toString().strip()));
  }

  @Test
  void aRepeatingTextDropsOnlyTheRealOverlap() {
    String text = "Una pila es LIFO: el último en entrar es el primero en salir. ".repeat(10);
    var first = text.substring(0, 400);
    var second = text.substring(400 - OVERLAP);

    var pages = NotebookTextJoiner.join(
        List.of(new NotebookPageText(1, first), new NotebookPageText(1, second)), OVERLAP);

    assertThat(pages).containsExactly(new NotebookPageText(1, text));
  }

  @Test
  void fragmentsWithoutOverlapGoOnANewLineAndEachPageStaysApart() {
    var pages = NotebookTextJoiner.join(List.of(
        new NotebookPageText(1, "Primera parte de la página uno."),
        new NotebookPageText(1, "Segunda parte, sin nada en común."),
        new NotebookPageText(2, "La página dos.")), OVERLAP);

    assertThat(pages).containsExactly(
        new NotebookPageText(1, "Primera parte de la página uno.\nSegunda parte, sin nada en común."),
        new NotebookPageText(2, "La página dos."));
  }

  @Test
  void anOverlapShorterThanTheMinimumOrLongerThanTheConfiguredOneIsKeptRepeated() {
    String tail = "fin de la idea.";
    var shortOverlap = NotebookTextJoiner.join(List.of(
        new NotebookPageText(1, "Primera parte y " + tail), new NotebookPageText(1, tail + " Sigue.")), OVERLAP);
    assertThat(shortOverlap).containsExactly(
        new NotebookPageText(1, "Primera parte y " + tail + "\n" + tail + " Sigue."));

    String shared = "x".repeat(30) + " compartido";
    var readWithMore = NotebookTextJoiner.join(List.of(
        new NotebookPageText(1, "Antes " + shared), new NotebookPageText(1, shared + " después")), 20);
    assertThat(readWithMore.get(0).text()).startsWith("Antes " + shared).endsWith(" después");
    assertThat(readWithMore.get(0).text().length())
        .isGreaterThan(("Antes " + shared + " después").length());
  }

  @Test
  void aShortCoincidenceIsNotTakenAsOverlapAndNothingGivesNoPages() {
    assertThat(NotebookTextJoiner.overlap("termina en pila.", "pila. Empieza otra idea", OVERLAP)).isZero();
    assertThat(NotebookTextJoiner.join(List.of(), OVERLAP)).isEmpty();
  }
}
