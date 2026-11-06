package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class TextSplitterTest {

  @Test
  void shortTextReturnsSinglePiece() {
    String text = "Texto breve que no supera el tamaño objetivo.";
    List<String> pieces = TextSplitter.splitPage(text, 500, 50);

    assertThat(pieces).containsExactly(text);
  }

  @Test
  void longProseIsSplitIntoMultiplePieces() {
    String text = "Esta es una oración larga para probar la partición de texto. ".repeat(20);
    List<String> pieces = TextSplitter.splitPage(text, 200, 20);

    assertThat(pieces.size()).isGreaterThan(1);
    assertThat(String.join(" ", pieces)).contains("Esta es una oración larga");
  }

  @Test
  void largeTablePropagatesHeaderRowAcrossSubsequentPieces() {
    String header = "| Columna A | Columna B |";
    String row = "| valor A123456789 | valor B123456789 |";
    StringBuilder tableBuilder = new StringBuilder(header).append("\n| --- | --- |\n");
    for (int i = 0; i < 40; i++) {
      tableBuilder.append(row).append("\n");
    }
    String table = tableBuilder.toString();

    List<String> pieces = TextSplitter.splitPage(table, 250, 30);

    assertThat(pieces.size()).isGreaterThan(1);
    for (int i = 0; i < pieces.size(); i++) {
      assertThat(pieces.get(i)).as("Pieza " + i + " debe comenzar con el encabezado de tabla")
          .startsWith(header);
    }
  }

  @Test
  void proseAndTableBlocksAreNotMixed() {
    String prose = "Párrafo introductorio que explica el contenido de la tabla a continuación.\n\n"
        + "Más explicaciones relevantes que forman parte de la prosa introductoria.";
    String table = "| ID | Descripción |\n| 1 | Primer elemento |\n| 2 | Segundo elemento |";
    String combined = prose + "\n\n" + table;

    List<String> pieces = TextSplitter.splitPage(combined, 1000, 50);

    assertThat(pieces).hasSize(2);
    assertThat(pieces.get(0)).isEqualTo(prose);
    assertThat(pieces.get(1)).isEqualTo(table);
  }

  @Test
  void tableWithOnlyHeaderAndSeparatorDoesNotDropContent() {
    String headerOnlyTable = "| Encabezado Largo A | Encabezado Largo B | Encabezado Largo C |\n| --- | --- | --- |";
    List<String> pieces = TextSplitter.splitPage(headerOnlyTable, 30, 5);

    assertThat(pieces).isNotEmpty();
    assertThat(pieces.get(0)).contains("Encabezado Largo A");
  }
}
