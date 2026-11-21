package ar.edu.utn.frc.tup.piv.llm.domain.notebook;

/** Valores del docente; null toma lo institucional.
 * @param resetDay dia de reinicio
 * @param resetHour hora, 0 a 23
 * @param resetMinute minuto, 0 a 59
 * @param notebookEnabled disponibilidad
 * @param studentKeyEnabled uso de key propia
 * @param priceCredits precio por pregunta */
public record NotebookCourseExtras(Integer resetDay, Integer resetHour, Integer resetMinute,
    Boolean notebookEnabled, Boolean studentKeyEnabled, Long priceCredits) {
  /** Sin nada fijado. */
  public static final NotebookCourseExtras NONE = new NotebookCourseExtras(null, null, null, null, null, null);
  /** Última hora del día. */
  private static final int MAX_HOUR = 23;
  /** Último minuto de la hora. */
  private static final int MAX_MINUTE = 59;

  /** Exige valores en rango cuando se fijan. */
  public NotebookCourseExtras {
    if (resetHour != null && (resetHour < 0 || resetHour > MAX_HOUR)
        || resetMinute != null && (resetMinute < 0 || resetMinute > MAX_MINUTE)
        || priceCredits != null && priceCredits < 0) {
      throw new IllegalArgumentException("Hora de reinicio o precio fuera de rango");
    }
  }

  /** @param institutionEnabled si la institución tiene el cuaderno disponible
   * @return si el cuaderno está disponible en el curso: nunca más que la institución */
  public boolean notebookOn(boolean institutionEnabled) {
    return institutionEnabled && !Boolean.FALSE.equals(notebookEnabled);
  }

  /** @param institutionAllows si la institución permite la key del alumno
   * @return si el alumno puede usar su key en el curso: nunca más que la institución */
  public boolean studentKeyOn(boolean institutionAllows) {
    return institutionAllows && !Boolean.FALSE.equals(studentKeyEnabled);
  }

  /** @param institutionPrice precio de la institución
   * @return precio por pregunta del curso; sin fijar, el de la institución */
  public long price(long institutionPrice) {
    return priceCredits == null ? institutionPrice : priceCredits;
  }

  /** @param institution reinicio de la institución
   * @param institutionPeriod período de la institución
   * @param period período que rige en el curso
   * @return cuándo se reinicia en el curso: lo no fijado toma lo de la
   *     institución, y su día solo si el período es el mismo */
  public NotebookResetTime reset(NotebookResetTime institution, InteractionPeriod institutionPeriod,
      InteractionPeriod period) {
    int hour = resetHour != null ? resetHour : institution.hour();
    int minute = resetMinute != null ? resetMinute : institution.minute();
    if (resetDay != null && new NotebookResetTime(resetDay, 0, 0).fits(period)) {
      return new NotebookResetTime(resetDay, hour, minute);
    }
    if (period == institutionPeriod) {
      return new NotebookResetTime(institution.day(), hour, minute);
    }
    return new NotebookResetTime(period == InteractionPeriod.DAILY ? null : 1, hour, minute);
  }
}
