package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.service.agent.StudentKeyUse;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookKeySource;
import java.util.List;

// Con qué key responde el cuaderno, qué eligió el alumno y por qué.
/** @param use key del alumno con la que responde, o {@code null}
 * @param reason por qué no usa la del alumno, o {@code null} si la usa
 * @param courseProviders proveedores del modelo del cuaderno en el curso
 * @param hasKey si el alumno tiene alguna key cargada
 * @param choice lo que eligió el alumno; sin key ni interruptor, la del curso
 * @param failure falla de su key del proveedor del curso, o {@code null} */
public record NotebookKeyChoice(StudentKeyUse use, String reason, List<String> courseProviders, boolean hasKey,
    NotebookKeySource choice, String failure) {
  /** El docente no deja usar la key del alumno. */
  public static final String SWITCH_OFF = "SWITCH_OFF";
  /** El alumno no tiene una key cargada. */
  public static final String NO_KEY = "NO_KEY";
  /** Su key no es del proveedor del modelo del curso y el curso no fijó un modelo usable para ella. */
  public static final String PROVIDER_MISMATCH = "PROVIDER_MISMATCH";
  /** El curso no tiene un modelo habilitado para el cuaderno. */
  public static final String NO_COURSE_MODEL = "NO_COURSE_MODEL";
  /** El alumno eligió la key del curso. */
  public static final String CHOSEN_COURSE = "CHOSEN_COURSE";
  /** Eligió su key, pero está fallando o suspendida: no responde con ninguna. */
  public static final String KEY_FAILING = "KEY_FAILING";

  /** Copia defensiva de los proveedores. */
  public NotebookKeyChoice {
    courseProviders = List.copyOf(courseProviders);
  }

  /** Sin elección guardada: la que responde, y su key sin falla.
   * @param useParam key del alumno, o {@code null}
   * @param reasonParam por qué no usa la del alumno
   * @param providersParam proveedores del modelo del curso
   * @param hasKeyParam si el alumno tiene alguna key cargada */
  public NotebookKeyChoice(StudentKeyUse useParam, String reasonParam, List<String> providersParam,
      boolean hasKeyParam) {
    this(useParam, reasonParam, providersParam, hasKeyParam,
        useParam == null ? NotebookKeySource.COURSE : NotebookKeySource.STUDENT, null);
  }

  /** @param use key del alumno
   * @param providers proveedores del modelo del curso
   * @return responde con la key del alumno */
  static NotebookKeyChoice student(StudentKeyUse use, List<String> providers) {
    return new NotebookKeyChoice(use, null, providers, true, NotebookKeySource.STUDENT, null);
  }

  /** @param reason por qué no usa la del alumno
   * @param providers proveedores del modelo del curso
   * @param hasKey si el alumno tiene alguna key cargada
   * @return responde con la key del curso, la única posible */
  static NotebookKeyChoice course(String reason, List<String> providers, boolean hasKey) {
    return new NotebookKeyChoice(null, reason, providers, hasKey, NotebookKeySource.COURSE, null);
  }

  /** @return {@code student} o {@code course}: con qué key responde */
  public String source() {
    return use == null ? "course" : "student";
  }

  /** @return si su key podría responder: activa y del proveedor del curso, o con un modelo fijado por el curso */
  public boolean applicable() {
    return use != null || (CHOSEN_COURSE.equals(reason) && failure == null);
  }

  /** @return si eligió su key y no sirve: el cuaderno no responde ni cae al curso */
  public boolean blocked() {
    return KEY_FAILING.equals(reason);
  }

  /** @return si rige el carril de la key propia: la usa, o la eligió y está fallando */
  public boolean ownLane() {
    return use != null || blocked();
  }
}
