package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookCourseSettingsService.Change;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.InteractionPeriod;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookCourseExtras;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookCoursePolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookFileLimits;
import java.util.Map;

// Cambio parcial: un campo que no vino se conserva; en null, vuelve al default.
/** @param maxFileMb tope por archivo, en MB
 * @param maxFiles cantidad de archivos
 * @param interactionLimit interacciones por período
 * @param interactionPeriod cada cuánto se restablecen
 * @param extras reinicio e interruptores
 * @param maxLinksAndNotes cantidad de links, videos y notas */
public record NotebookSettingsPatch(Field<Long> maxFileMb, Field<Integer> maxFiles, Field<Integer> interactionLimit,
    Field<InteractionPeriod> interactionPeriod, Extras extras, Field<Integer> maxLinksAndNotes) {

  /** Sin el tope de links y notas: lo fijado se conserva.
   * @param mbParam tope por archivo, en MB
   * @param filesParam cantidad de archivos
   * @param limitParam interacciones por período
   * @param periodParam cada cuánto se restablecen
   * @param extrasParam reinicio e interruptores */
  public NotebookSettingsPatch(Field<Long> mbParam, Field<Integer> filesParam, Field<Integer> limitParam,
      Field<InteractionPeriod> periodParam, Extras extrasParam) {
    this(mbParam, filesParam, limitParam, periodParam, extrasParam, Field.absent());
  }

  /** @param mbParam tope por archivo, en MB
   * @param filesParam cantidad de archivos
   * @param limitParam interacciones por período
   * @param periodParam cada cuánto se restablecen */
  public NotebookSettingsPatch(Field<Long> mbParam, Field<Integer> filesParam, Field<Integer> limitParam,
      Field<InteractionPeriod> periodParam) {
    this(mbParam, filesParam, limitParam, periodParam, Extras.NONE, Field.absent());
  }

  /** @param stored lo fijado hasta ahora, o {@code null}
   * @return el cambio completo, con lo que no vino tomado de lo fijado */
  Change mergedWith(NotebookCoursePolicy.Overrides stored) {
    var files = stored == null ? new NotebookFileLimits.Overrides(null, null, null) : stored.files();
    var interactions = stored == null ? null : stored.interactions();
    var kept = stored == null ? NotebookCourseExtras.NONE : stored.extras();
    Long bytes = maxFileMb.present() ? bytesOf(maxFileMb.value()) : files.maxFileBytes();
    // Cambiar el período sin mandar límite ni día toma los del período nuevo:
    // un límite o un día pensado para otro período no se arrastra.
    boolean periodChanges = interactionPeriod.present();
    Integer storedLimit = interactions == null || periodChanges ? null : interactions.limit();
    Integer storedDay = periodChanges ? null : kept.resetDay();
    var mergedExtras = new NotebookCourseExtras(extras.resetDay().or(storedDay),
        extras.resetHour().or(kept.resetHour()), extras.resetMinute().or(kept.resetMinute()),
        extras.notebookEnabled().or(kept.notebookEnabled()), extras.studentKeyEnabled().or(kept.studentKeyEnabled()),
        extras.studentKeyDailyLimit().or(kept.studentKeyDailyLimit()));
    return new Change(bytes, maxFiles.or(files.maxFiles()), interactionLimit.or(storedLimit),
        interactionPeriod.or(interactions == null ? null : interactions.period()), mergedExtras,
        maxLinksAndNotes.or(files.maxLinksAndNotes()));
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

  /** @param resetDay día del reinicio
   * @param resetHour hora del reinicio
   * @param resetMinute minutos del reinicio
   * @param notebookEnabled si el cuaderno está disponible
   * @param studentKeyEnabled si el alumno puede usar su key
   * @param studentKeyDailyLimit tope diario con la key propia */
  public record Extras(Field<Integer> resetDay, Field<Integer> resetHour, Field<Integer> resetMinute,
      Field<Boolean> notebookEnabled, Field<Boolean> studentKeyEnabled, Field<Integer> studentKeyDailyLimit) {
    /** Ninguno vino. */
    public static final Extras NONE = new Extras(Field.absent(), Field.absent(), Field.absent(), Field.absent(),
        Field.absent(), Field.absent());

    /** Sin el tope diario con la key propia: lo fijado se conserva.
     * @param dayParam día del reinicio
     * @param hourParam hora del reinicio
     * @param minuteParam minutos del reinicio
     * @param notebookParam si el cuaderno está disponible
     * @param studentKeyParam si el alumno puede usar su key */
    public Extras(Field<Integer> dayParam, Field<Integer> hourParam, Field<Integer> minuteParam,
        Field<Boolean> notebookParam, Field<Boolean> studentKeyParam) {
      this(dayParam, hourParam, minuteParam, notebookParam, studentKeyParam, Field.absent());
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
