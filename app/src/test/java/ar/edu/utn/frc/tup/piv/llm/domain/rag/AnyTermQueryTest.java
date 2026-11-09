package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** Paso 6 del plan léxico: consulta OR saneada para {@code to_tsquery}. */
class AnyTermQueryTest {

  @Test
  void joinsTheWordsWithOrInTheirOrderAndWithoutRepeats() {
    assertThat(AnyTermQuery.of("¿Qué es la observabilidad y qué señales usa?"))
        .isEqualTo("qué | es | la | observabilidad | señales | usa");
  }

  // Ningún signo del enunciado llega a to_tsquery: comillas, operadores, dos puntos, paréntesis,
  // asterisco y barra invertida separan palabras.
  @Test
  void dropsEveryTsquerySyntaxCharacter() {
    String query = AnyTermQuery.of("'a' \"pila\" & cola | !lifo : (fifo) <-> heap:* \\ap");

    assertThat(query).isEqualTo("pila | cola | lifo | fifo | heap | ap");
    assertThat(query.replace(" | ", " ")).matches("[\\p{L}\\p{Nd} ]+");
  }

  @Test
  void anEmptyOrSymbolOnlyTextHasNoTerms() {
    assertThat(AnyTermQuery.of(null)).isEmpty();
    assertThat(AnyTermQuery.of("   ")).isEmpty();
    assertThat(AnyTermQuery.of("¿? & | ! : () '\"")).isEmpty();
    assertThat(AnyTermQuery.of("a b 1 2")).isEmpty();
  }

  // Una tilde escrita como marca aparte (NFD) no parte la palabra.
  @Test
  void aDecomposedAccentKeepsTheWordWhole() {
    assertThat(AnyTermQuery.of("sen\u0303al")).isEqualTo("se\u00f1al");
  }

  @Test
  void keepsDigitsAndCapsTheNumberOfTerms() {
    assertThat(AnyTermQuery.of("HTTP2 y SHA256")).isEqualTo("http2 | sha256");

    String longText = IntStream.range(0, 50).mapToObj(i -> "palabra" + i)
        .collect(Collectors.joining(" "));
    assertThat(AnyTermQuery.of(longText).split(" \\| ")).hasSize(AnyTermQuery.MAX_TERMS);
  }
}
