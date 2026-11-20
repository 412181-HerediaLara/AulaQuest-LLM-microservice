package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.service.agent.StudentKeyUse;
import java.util.List;

/** Con qué key responde el cuaderno y, si no es la del alumno, por qué.
 * @param use key del alumno con la que responde, o {@code null} si es la del curso
 * @param reason por qué no usa la del alumno, o {@code null} si la usa
 * @param courseProviders proveedores del modelo del cuaderno en el curso
 * @param hasKey si el alumno tiene alguna key activa */
public record NotebookKeyChoice(StudentKeyUse use, String reason, List<String> courseProviders, boolean hasKey) {
  /** El docente no deja usar la key del alumno. */
  public static final String SWITCH_OFF = "SWITCH_OFF";
  /** El alumno no tiene una key activa. */
  public static final String NO_KEY = "NO_KEY";
  /** Su key no es del proveedor del modelo del curso. */
  public static final String PROVIDER_MISMATCH = "PROVIDER_MISMATCH";
  /** El curso no tiene un modelo habilitado para el cuaderno. */
  public static final String NO_COURSE_MODEL = "NO_COURSE_MODEL";

  /** Copia defensiva de los proveedores. */
  public NotebookKeyChoice {
    courseProviders = List.copyOf(courseProviders);
  }

  /** @param use key del alumno
   * @param providers proveedores del modelo del curso
   * @return responde con la key del alumno */
  static NotebookKeyChoice student(StudentKeyUse use, List<String> providers) {
    return new NotebookKeyChoice(use, null, providers, true);
  }

  /** @param reason por qué no usa la del alumno
   * @param providers proveedores del modelo del curso
   * @param hasKey si el alumno tiene alguna key activa
   * @return responde con la key del curso */
  static NotebookKeyChoice course(String reason, List<String> providers, boolean hasKey) {
    return new NotebookKeyChoice(null, reason, providers, hasKey);
  }

  /** @return {@code student} o {@code course} */
  public String source() {
    return use == null ? "course" : "student";
  }
}
