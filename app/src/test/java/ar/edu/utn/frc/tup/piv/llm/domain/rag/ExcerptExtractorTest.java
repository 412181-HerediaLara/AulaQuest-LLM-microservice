package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Calidad del extracto de una cita (SDD 09, AC-1 a AC-3). */
class ExcerptExtractorTest {

  private static final int MAX = 300;

  @Test
  void skipsTheSourceHeaderBeforeScoring() {
    String content =
        "[Fuente: \"apunte.pdf\" | Pág. 4 | Figura/Diagrama: Flujo]\n"
            + "Tipo: flujo\n\n"
            + "La evaluación formativa permite ajustar la enseñanza durante el proceso y no solo al"
            + " final del cuatrimestre.\n\n"
            + "| 0 | 0 | 0 |\n| 0 | 0 | 0 |";

    String excerpt = ExcerptExtractor.extract(content, MAX);

    assertThat(excerpt).doesNotStartWith("[Fuente:");
    assertThat(excerpt).doesNotContain("|");
    assertThat(excerpt).contains("evaluación formativa");
  }

  @Test
  void prefersTheSentenceThatAnswersOverATableOfZeros() {
    String content =
        "| Indicador | Valor |\n| --- | --- |\n| 0 | 0 |\n| 0 | 0 |\n\n"
            + "La respuesta correcta es la opción B porque el algoritmo ordena por clave antes de"
            + " recorrer la lista completa del ejercicio propuesto.\n\n"
            + "| Otro | Valor |\n| 0 | 0 |";

    String excerpt = ExcerptExtractor.extract(content, MAX, "¿cuál es la opción correcta?").text();

    assertThat(excerpt).contains("La respuesta correcta es la opción B");
    assertThat(excerpt).doesNotContain("|");
  }

  @Test
  void aTableOnlyChunkBecomesCaptionAndCollapsedRows() {
    String content = "| 0 | 0 | 0 |\n| --- | --- | --- |\n| 1 | 2 | 3 |\n| 4 | 5 | 6 |";

    ExcerptExtractor.Excerpt excerpt = ExcerptExtractor.extract(content, MAX, null);

    assertThat(excerpt.prose()).isFalse();
    assertThat(excerpt.text()).doesNotContain("|");
    assertThat(excerpt.text()).doesNotContain("---");
    assertThat(excerpt.text()).contains("1", "2", "3");
  }

  @Test
  void neverCutsAWordInHalfAndRespectsTheLimit() {
    String content = "palabra ".repeat(200);

    String excerpt = ExcerptExtractor.extract(content, MAX);

    assertThat(excerpt.length()).isLessThanOrEqualTo(MAX);
    assertThat(excerpt).doesNotEndWith("palab");
    assertThat(excerpt.endsWith("palabra")).isTrue();
  }

  @Test
  void cutsAtTheLastCompleteSentenceWhenPossible() {
    String content =
        "Primera oración completa que aporta contexto suficiente para el alumno. "
            + "Segunda oración que explica el concepto central del tema con más detalle. "
            + "Tercera oración que no debería entrar porque excede el límite configurado del extracto.";

    String excerpt = ExcerptExtractor.extract(content, 150);

    assertThat(excerpt.length()).isLessThanOrEqualTo(150);
    assertThat(excerpt).endsWith(".");
  }

  @Test
  void aBlankOrNullContentProducesAnEmptyExcerpt() {
    assertThat(ExcerptExtractor.extract(null, MAX)).isEmpty();
    assertThat(ExcerptExtractor.extract("   ", MAX)).isEmpty();
    assertThat(ExcerptExtractor.extract("texto", 0)).isEmpty();
  }

  @Test
  void aSingleWordFitsOrIsReturnedWhole() {
    assertThat(ExcerptExtractor.extract("palabra", 300)).isEqualTo("palabra");
    assertThat(ExcerptExtractor.extract("palabra", 3)).isEqualTo("pal");
  }

  @Test
  void anEmojiIsNeverCutInTheMiddleOfItsSurrogatePair() {
    String content = "a" + "😀".repeat(200);

    String excerpt = ExcerptExtractor.extract(content, 100);

    assertThat(excerpt).isNotEmpty();
    assertThat(excerpt.codePointCount(0, excerpt.length())).isEqualTo(50);
    assertThat(Character.isHighSurrogate(excerpt.charAt(excerpt.length() - 1))).isFalse();
  }

  @Test
  void aChunkOfOnlyPipesNeverStartsWithPipes() {
    String content = "||||\n----\n||||\n----";

    String excerpt = ExcerptExtractor.extract(content, MAX);

    assertThat(excerpt).doesNotStartWith("|");
    assertThat(excerpt).doesNotStartWith("---");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "[Fuente: \"x.pdf\" | Pág. 1 | Tabla]\n| a | b |\n| 0 | 0 |",
        "| a | b |\n| 0 | 0 |\n\n| c | d |",
        "```mermaid\ngraph TD\nA-->B\n```\n\nLa estructura muestra el flujo de datos entre los"
            + " componentes del sistema completo.",
        "Un árbol binario de búsqueda mantiene sus claves ordenadas para búsquedas eficientes."
      })
  void everyExtractStartsWithUsefulText(String content) {
    String excerpt = ExcerptExtractor.extract(content, MAX);

    assertThat(excerpt).doesNotStartWith("[Fuente:");
    assertThat(excerpt).doesNotStartWith("|");
    assertThat(excerpt).doesNotStartWith("---");
    assertThat(excerpt.length()).isLessThanOrEqualTo(MAX);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "Un árbol AVL es un árbol binario de búsqueda auto-balanceable.",
        "| Operación | Complejidad |\n| Búsqueda | O(log n) |\n\nEl balance garantiza la cota.",
        "```java\nint x = 1;\n```\n\nTexto explicativo del código mostrado en el apunte.",
        "Párrafo corto."
      })
  void extractIsIdempotent(String content) {
    String firstPass = ExcerptExtractor.extract(content, MAX);
    String secondPass = ExcerptExtractor.extract(firstPass, MAX);

    assertThat(secondPass).isEqualTo(firstPass);
  }
}
