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

  // Revisión del PR #456: con más de 32 términos distintos se quedan los primeros 32, en orden.
  // Los repetidos no ocupan lugar, así que un término del final solo se pierde si antes hay 32
  // distintos (un enunciado de unas 50 palabras de contenido).
  @Test
  void beyondTheCapTheFirstDistinctTermsAreKept() {
    String longText = IntStream.range(0, 40).mapToObj(i -> "palabra" + i)
        .collect(Collectors.joining(" ")) + " pila";
    String repeated = "pila ".repeat(40) + "cola";

    assertThat(AnyTermQuery.of(longText))
        .startsWith("palabra0 | palabra1 | ")
        .endsWith("| palabra31")
        .doesNotContain("palabra32")
        .doesNotContain("pila");
    assertThat(AnyTermQuery.of(repeated)).isEqualTo("pila | cola");
  }
}
