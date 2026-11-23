package ar.edu.utn.frc.tup.piv.llm.domain.notebook;

import java.util.Locale;
import java.util.Optional;

/** Con qué key quiere el alumno que le responda el cuaderno. */
public enum NotebookKeySource {
  /** La del curso, con su límite y sus créditos. */
  COURSE,
  /** La propia, con el tope diario antiabuso. */
  STUDENT;

  /** @return el nombre del contrato: {@code course} o {@code student} */
  public String wireName() {
    return name().toLowerCase(Locale.ROOT);
  }

  /** @param value nombre recibido, sin distinguir mayúsculas
   * @return la fuente, o vacío si no es ninguna */
  public static Optional<NotebookKeySource> parse(String value) {
    if (value == null) {
      return Optional.empty();
    }
    for (NotebookKeySource source : values()) {
      if (source.name().equalsIgnoreCase(value.strip())) {
        return Optional.of(source);
      }
    }
    return Optional.empty();
  }
}
