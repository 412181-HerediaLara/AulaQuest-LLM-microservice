package ar.edu.utn.frc.tup.piv.llm.domain.notebook;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** Reglas puras de las notas propias: formatos, largo mínimo y huella del texto. */
class NotebookNoteDomainTest {

  @Test
  void theFormatIsParsedWhateverTheCaseAndKnowsItsMediaTypeAndWireName() {
    assertThat(NoteFormat.parse("md")).contains(NoteFormat.MD);
    assertThat(NoteFormat.parse(" HTML ")).contains(NoteFormat.HTML);
    assertThat(NoteFormat.parse("Txt")).contains(NoteFormat.TXT);
    assertThat(NoteFormat.parse("pdf")).isEmpty();
    assertThat(NoteFormat.parse("")).isEmpty();
    assertThat(NoteFormat.parse(null)).isEmpty();
    assertThat(NoteFormat.MD.mediaType()).isEqualTo("text/markdown");
    assertThat(NoteFormat.HTML.mediaType()).isEqualTo("text/html");
    assertThat(NoteFormat.TXT.mediaType()).isEqualTo("text/plain");
    assertThat(NoteFormat.HTML.wire()).isEqualTo("html");
  }

  @Test
  void aNoteWithLessTextThanAFileNeedsIsTooShortIgnoringSurroundingSpaces() {
    assertThat(NotebookNote.tooShort(null)).isTrue();
    assertThat(NotebookNote.tooShort("   " + "a".repeat(NotebookUploads.MIN_TEXT_CHARS - 1) + "   ")).isTrue();
    assertThat(NotebookNote.tooShort("a".repeat(NotebookUploads.MIN_TEXT_CHARS))).isFalse();
  }

  @Test
  void theHashIsStableAndDependsOnlyOnTheText() {
    String text = "Una pila es LIFO. ".repeat(10);

    assertThat(NotebookNote.hashOf(text)).hasSize(64).isEqualTo(NotebookNote.hashOf(text));
    assertThat(NotebookNote.hashOf(text)).isNotEqualTo(NotebookNote.hashOf(text + "."));
  }

  @Test
  void aNoteIsASourceKindWithItsOwnPlainFailureThatCannotBeRetried() {
    assertThat(NotebookSourceKind.valueOf("NOTE")).isEqualTo(NotebookSourceKind.NOTE);
    assertThat(NotebookFailure.of("NOTE_TOO_SHORT").message()).contains("nota").doesNotContain("Exception");
    assertThat(NotebookFailure.isRetryable("NOTE_TOO_SHORT")).isFalse();
  }
}
