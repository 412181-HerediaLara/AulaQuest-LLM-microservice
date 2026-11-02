package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class CodeBlocksTest {

  @Test
  void removesAFencedCodeBlockAndKeepsTheSurroundingProse() {
    String text =
        "Resolvé el siguiente ejercicio:\n\n"
            + "```java\nfor (int i = 0; i < n; i++) {\n  if (a[i] > max) max = a[i];\n}\n```";

    String result = CodeBlocks.withoutCode(text);

    assertThat(result).isEqualTo("Resolvé el siguiente ejercicio:");
    assertThat(result).doesNotContain("for (", "```", "a[i]");
  }

  @Test
  void keepsMermaidBecauseItIsDiagramStructure() {
    String text =
        "El flujo se muestra a continuación:\n\n"
            + "```mermaid\ngraph TD\nA-->B\n```\n\nFin de la explicación.";

    String result = CodeBlocks.withoutCode(text);

    assertThat(result).contains("```mermaid", "graph TD", "A-->B");
    assertThat(result).startsWith("El flujo");
  }

  @Test
  void removesTildeFencesToo() {
    String text = "Antes.\n\n~~~python\nprint('oculto')\n~~~\n\nDespués.";

    String result = CodeBlocks.withoutCode(text);

    assertThat(result).isEqualTo("Antes.\n\nDespués.");
  }

  @Test
  void removesAnUnclosedFenceToTheEnd() {
    String text = "Explicación previa.\n\n```sql\nselect * from alumnos";

    String result = CodeBlocks.withoutCode(text);

    assertThat(result).isEqualTo("Explicación previa.");
  }

  @Test
  void leavesTextWithoutFencesUntouched() {
    String text = "Prosa con `código inline` que no es un bloque.";

    assertThat(CodeBlocks.withoutCode(text)).isEqualTo(text);
  }

  @Test
  void aNullTextStaysNull() {
    assertThat(CodeBlocks.withoutCode(null)).isNull();
  }
}
