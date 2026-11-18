package ar.edu.utn.frc.tup.piv.llm.domain.notebook;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** La selección no repite fuentes, conserva el orden y distingue «todo el
 * material» (nulo) de «ninguno» (vacío). */
class NotebookSourceSelectionTest {
  private static final UUID A = UUID.randomUUID();
  private static final UUID B = UUID.randomUUID();

  @Test
  void repeatedSourcesAreDroppedKeepingTheOrderTheyWereChosen() {
    var selection = new NotebookSourceSelection(List.of(B, A, B), List.of(A, A));

    assertThat(selection.documentIds()).containsExactly(B, A);
    assertThat(selection.ownSourceIds()).containsExactly(A);
  }

  @Test
  void aNullListOfDocumentsMeansAllTheMaterialAndAnEmptyOneMeansNone() {
    assertThat(new NotebookSourceSelection(null, null).documentIds()).isNull();
    assertThat(new NotebookSourceSelection(null, null).ownSourceIds()).isEmpty();
    assertThat(new NotebookSourceSelection(List.of(), List.of()).documentIds()).isNotNull().isEmpty();
    assertThat(NotebookSourceSelection.ALL.documentIds()).isNull();
  }
}
