package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import java.util.List;
import java.util.Map;
import org.springframework.dao.DuplicateKeyException;

/** Inserta una familia con nombre único por curso y, si el índice choca,
 * responde el código de "nombre tomado" en lugar del error genérico. */
final class UniqueNameInsert {
  private UniqueNameInsert() {
  }

  /** Ejecuta la inserción y traduce solo el choque del índice del nombre.
   * @param insert inserción de la familia
   * @param constraint índice único del nombre
   * @param code código del catálogo para el choque
   * @param name nombre que se quiso usar */
  static void run(Runnable insert, String constraint, String code, String name) {
    try {
      insert.run();
    } catch (DuplicateKeyException duplicate) {
      String cause = duplicate.getMostSpecificCause().getMessage();
      if (cause == null || !cause.contains(constraint)) {
        throw duplicate;
      }
      throw new CodedException(code, "Ya existe otro recurso del curso con ese nombre",
          Map.<String, Object>of("name", name), List.of(), duplicate);
    }
  }
}
