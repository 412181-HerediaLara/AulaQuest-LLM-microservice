package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookCourseSettingsService.Change;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.InteractionPeriod;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookCoursePolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookFileLimits;
import java.util.Map;

/** Cambio parcial del docente: cada campo puede no venir (se conserva lo
 * fijado), venir en {@code null} (vuelve al default) o traer un valor.
 * @param maxFileMb tope por archivo, en MB
 * @param maxFiles cantidad de archivos
 * @param interactionLimit interacciones por período
 * @param interactionPeriod cada cuánto se restablecen */
public record NotebookSettingsPatch(Field<Long> maxFileMb, Field<Integer> maxFiles, Field<Integer> interactionLimit,
    Field<InteractionPeriod> interactionPeriod) {

  /** @param stored lo fijado hasta ahora, o {@code null}
   * @return el cambio completo, con lo que no vino tomado de lo fijado */
  Change mergedWith(NotebookCoursePolicy.Overrides stored) {
    var files = stored == null ? new NotebookFileLimits.Overrides(null, null) : stored.files();
    var interactions = stored == null ? null : stored.interactions();
    Long bytes = maxFileMb.present() ? bytesOf(maxFileMb.value()) : files.maxFileBytes();
    // Cambiar el período sin mandar límite toma el default del período nuevo:
    // un límite pensado para otro período no se arrastra.
    Integer storedLimit = interactions == null || interactionPeriod.present() ? null : interactions.limit();
    return new Change(bytes, maxFiles.or(files.maxFiles()), interactionLimit.or(storedLimit),
        interactionPeriod.or(interactions == null ? null : interactions.period()));
  }

  // Un valor que desborda al pasarlo a bytes es fuera de rango, nunca un tope
  // chico que dio la vuelta.
  private static Long bytesOf(Long megabytes) {
    if (megabytes == null) {
      return null;
    }
    try {
      return Math.multiplyExact(megabytes, NotebookFileLimits.BYTES_PER_MB);
    } catch (ArithmeticException overflow) {
      throw CatalogCodes.unprocessable("El valor de max_file_mb está fuera de rango",
          NotebookCourseSettingsService.MAX_FILE_MB, CatalogCodes.VALIDATION_OUT_OF_RANGE, Map.of(), overflow);
    }
  }

  /** Un campo del pedido.
   * @param <T> tipo del valor
   * @param present si vino en el pedido
   * @param value su valor, {@code null} si vino en null o no vino */
  public record Field<T>(boolean present, T value) {
    /** @param <T> tipo del valor
     * @return un campo que no vino */
    public static <T> Field<T> absent() {
      return new Field<>(false, null);
    }

    /** @param <T> tipo del valor
     * @param value valor que vino, o {@code null}
     * @return un campo que vino */
    public static <T> Field<T> of(T value) {
      return new Field<>(true, value);
    }

    T or(T current) {
      return present ? value : current;
    }
  }
}
