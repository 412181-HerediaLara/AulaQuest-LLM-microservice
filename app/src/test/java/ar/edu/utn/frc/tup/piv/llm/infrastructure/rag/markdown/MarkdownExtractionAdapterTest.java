package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag.markdown;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedPage;
import java.util.List;
import org.junit.jupiter.api.Test;

class MarkdownExtractionAdapterTest {

  private final MarkdownExtractionAdapter adapter = new MarkdownExtractionAdapter();

  @Test
  void splitsByHeadingAndKeepsTheBreadcrumb() {
    String markdown = """
        # Arquitectura

        Texto introductorio.

        ## Capas

        La capa de dominio no conoce Spring.

        ### Puertos

        Los puertos son interfaces.
        """;

    List<ExtractedPage> pages =
        adapter.extract(markdown, "docs/02-arquitectura/01-capas.md", "abc123");

    assertThat(pages).hasSize(3);
    assertThat(pages.get(0).text()).startsWith("Arquitectura");
    assertThat(pages.get(1).text()).startsWith("Arquitectura > Capas");
    assertThat(pages.get(2).text()).startsWith("Arquitectura > Capas > Puertos");
    assertThat(pages).allSatisfy(page -> {
      assertThat(page.sourcePath()).isEqualTo("docs/02-arquitectura/01-capas.md");
      assertThat(page.sourceRevision()).isEqualTo("abc123");
    });
  }

  @Test
  void keepsCodeBlocksAndDiscardsHtml() {
    String markdown = """
        # Ejemplo

        <script>alert('x')</script>

        ```java
        record Puertos() {}
        ```
        """;

    List<ExtractedPage> pages = adapter.extract(markdown, "docs/02-ejemplo/01-code.md", "sha");

    assertThat(pages).hasSize(1);
    assertThat(pages.get(0).text()).contains("record Puertos() {}");
    assertThat(pages.get(0).text()).doesNotContain("script");
  }

  @Test
  void returnsOnePageWhenThereAreNoHeadings() {
    List<ExtractedPage> pages = adapter.extract("Solo texto suelto.", "README.md", "sha");

    assertThat(pages).hasSize(1);
    assertThat(pages.get(0).text()).isEqualTo("Solo texto suelto.");
  }

  @Test
  void blankMarkdownProducesNoPages() {
    assertThat(adapter.extract("  ", "README.md", "sha")).isEmpty();
    assertThat(adapter.extract(null, "README.md", "sha")).isEmpty();
  }
}
