package ar.edu.utn.frc.tup.piv.llm.domain.notebook;

import java.util.List;
import java.util.Objects;

// Lo que va adentro del PDF de un resumen (SDD 22, §5.4): el título, cada
// sección ya escrita en Markdown, con sus citas [n], y las fuentes consultadas
// en el orden de esos números.
// - title: título del documento
// - sections: secciones en el orden del plan
// - sources: nombres de las fuentes citadas: la fuente [n] es la posición n − 1
public record PdfContent(String title, List<Section> sections, List<String> sources) {

  /** Una sección escrita.
   * @param title título de la sección
   * @param markdown cuerpo en Markdown, sin el título
   * @param uncovered si las fuentes no traían material */
  public record Section(String title, String markdown, boolean uncovered) {
    /** Exige título y cuerpo. */
    public Section {
      Objects.requireNonNull(title, "title");
      markdown = body(markdown);
    }

    // Sin cuerpo queda vacío; si no, sin espacios en los bordes.
    private static String body(String markdown) {
      return markdown == null ? "" : markdown.strip();
    }

    /** @return la cantidad de palabras del cuerpo */
    public int words() {
      return markdown.isBlank() ? 0 : markdown.split("\\s+").length;
    }

    /** @param newMarkdown cuerpo nuevo
     * @return la misma sección con otro cuerpo */
    public Section withMarkdown(String newMarkdown) {
      return new Section(title, newMarkdown, uncovered);
    }
  }

  /** Copia defensiva. */
  public PdfContent {
    Objects.requireNonNull(title, "title");
    sections = List.copyOf(Objects.requireNonNullElse(sections, List.of()));
    sources = List.copyOf(Objects.requireNonNullElse(sources, List.of()));
  }

  /** @return el índice de la sección con más palabras, o −1 si no hay */
  public int longestSection() {
    int longest = -1;
    for (int i = 0; i < sections.size(); i++) {
      if (longest < 0 || sections.get(i).words() > sections.get(longest).words()) {
        longest = i;
      }
    }
    return longest;
  }

  /** @param index sección
   * @param section sección nueva
   * @return el mismo contenido con esa sección reemplazada */
  public PdfContent withSection(int index, Section section) {
    var copy = new java.util.ArrayList<>(sections);
    copy.set(index, section);
    return new PdfContent(title, copy, sources);
  }
}
