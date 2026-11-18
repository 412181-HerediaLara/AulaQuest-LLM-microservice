package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Encabezados y pies de página del material (registro 2026-11-14). */
class RepeatedLinesTest {

  private static final String HEADER = "Programación IV – Back End Material de Estudio - U4 Pág. ";

  // El número de página cambia y el encabezado igual se reconoce.
  @Test
  void aHeaderRepeatedOnEveryPageIsRecognizedDespiteThePageNumber() {
    List<String> chunks = new ArrayList<>();
    for (int page = 1; page <= 10; page++) {
      chunks.add(HEADER + page + " \nContenido propio de la página " + "x".repeat(page) + ".");
      chunks.add("Continuación sin encabezado número " + "y".repeat(page) + ".");
    }

    Set<String> repeated = RepeatedLines.of(chunks);

    assertThat(repeated).containsExactly("programación iv – back end material de estudio - u pág.");
    assertThat(RepeatedLines.strip(chunks.get(4), repeated))
        .isEqualTo("Contenido propio de la página xxx.");
  }

  // El solapamiento repite una línea en dos fragmentos vecinos: eso es contenido.
  @Test
  void aLineSharedByOverlappingNeighboursIsContent() {
    List<String> chunks = List.of("Una idea.\nLínea compartida por el solapamiento.",
        "Línea compartida por el solapamiento.\nOtra idea.", "Tercera.", "Cuarta.", "Quinta.");

    assertThat(RepeatedLines.of(chunks)).isEmpty();
  }

  // En un documento largo no alcanzan cuatro: tiene que estar en la quinta parte.
  @Test
  void inALongDocumentTheLineHasToBeInAFifthOfTheChunks() {
    List<String> chunks = new ArrayList<>();
    for (int i = 0; i < 40; i++) {
      chunks.add(i < 7 ? "Ejemplo de uso\nTexto " + "z".repeat(i) : "Texto " + "w".repeat(i));
    }
    assertThat(RepeatedLines.of(chunks)).isEmpty();
    chunks.set(7, "Ejemplo de uso\nOtro texto");
    assertThat(RepeatedLines.of(chunks)).containsExactly("ejemplo de uso");
  }

  // Un número de página o una viñeta sueltos no son encabezado: no tienen tres letras.
  @Test
  void linesWithoutThreeLettersNeverCount() {
    List<String> chunks = List.of("12\n•\nA", "13\n•\nB", "14\n•\nC", "15\n•\nD");

    assertThat(RepeatedLines.of(chunks)).isEmpty();
  }

  // Revisión del PR #510: en un apunte de código chico, las líneas de código que se repiten
  // son contenido; el encabezado del mismo apunte se sigue reconociendo.
  @Test
  void repeatedCodeLinesAreContent() {
    List<String> chunks = new ArrayList<>();
    for (int i = 1; i <= 12; i++) {
      chunks.add(i <= 4
          ? "Apunte de Java\n@Override\npublic static void main(String[] args) {\n"
              + "return result;\nmap.put(key, value)\nTexto " + "q".repeat(i)
          : "Texto " + "r".repeat(i));
    }

    Set<String> repeated = RepeatedLines.of(chunks);

    assertThat(repeated).containsExactly("apunte de java");
    assertThat(RepeatedLines.strip(chunks.get(0), repeated)).isEqualTo(
        "@Override\npublic static void main(String[] args) {\nreturn result;\n"
            + "map.put(key, value)\nTexto q");
  }

  // Un paréntesis separado del texto o el mail de un pie de página no son código.
  @Test
  void aFooterWithASpacedParenthesisOrAnEmailIsStillRecognized() {
    List<String> chunks = new ArrayList<>();
    for (int i = 1; i <= 4; i++) {
      chunks.add("Unidad 4 (Observabilidad) - Pág. " + i + "\nconsultas@utn.edu.ar\nTexto "
          + "p".repeat(i));
    }

    assertThat(RepeatedLines.of(chunks))
        .containsExactlyInAnyOrder("unidad (observabilidad) - pág.", "consultas@utn.edu.ar");
  }

  @Test
  void withoutRepeatedLinesTheTextIsTheSame() {
    String text = "Línea uno\r\nLínea dos";

    assertThat(RepeatedLines.strip(text, Set.of())).isSameAs(text);
    assertThat(RepeatedLines.strip(text, null)).isSameAs(text);
    assertThat(RepeatedLines.strip(text, Set.of("otra línea"))).isSameAs(text);
    assertThat(RepeatedLines.strip(null, Set.of("otra línea"))).isNull();
  }

  @Test
  void anEmptyDocumentHasNoRepeatedLines() {
    assertThat(RepeatedLines.of(null)).isEmpty();
    assertThat(RepeatedLines.of(List.of())).isEmpty();
  }
}
