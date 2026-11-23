package ar.edu.utn.frc.tup.piv.llm.domain.notebook;

/** @param resetDay dia de reinicio; null toma lo institucional
 * @param resetHour hora, 0 a 23
 * @param resetMinute minuto, 0 a 59
 * @param notebookEnabled disponibilidad
 * @param studentKeyEnabled uso de key propia
 * @param studentKeyDailyLimit tope con key propia; null, el institucional */
public record NotebookCourseExtras(Integer resetDay, Integer resetHour, Integer resetMinute,
    Boolean notebookEnabled, Boolean studentKeyEnabled, Integer studentKeyDailyLimit) {
  /** Sin nada fijado. */
  public static final NotebookCourseExtras NONE = new NotebookCourseExtras(null, null, null, null, null, null);
  /** Última hora del día. */
  private static final int MAX_HOUR = 23;
  /** Último minuto de la hora. */
  private static final int MAX_MINUTE = 59;

  /** Exige valores en rango cuando se fijan. */
  public NotebookCourseExtras {
    if (resetHour != null && (resetHour < 0 || resetHour > MAX_HOUR)
        || resetMinute != null && (resetMinute < 0 || resetMinute > MAX_MINUTE)) {
      throw new IllegalArgumentException("Hora de reinicio fuera de rango");
    }
    if (studentKeyDailyLimit != null && studentKeyDailyLimit <= 0) {
      throw new IllegalArgumentException("El tope diario con la key propia es positivo");
    }
  }

  /** Sin tope diario propio con la key del alumno.
   * @param dayParam dia de reinicio
   * @param hourParam hora, 0 a 23
   * @param minuteParam minuto, 0 a 59
   * @param notebookParam disponibilidad
   * @param studentKeyParam uso de key propia */
  public NotebookCourseExtras(Integer dayParam, Integer hourParam, Integer minuteParam, Boolean notebookParam,
      Boolean studentKeyParam) {
    this(dayParam, hourParam, minuteParam, notebookParam, studentKeyParam, null);
  }

  /** @param institution tope diario de la institución
   * @return el tope con key propia en el curso, nunca sobre el institucional */
  public int ownKeyDailyOn(int institution) {
    return studentKeyDailyLimit == null ? institution : Math.min(studentKeyDailyLimit, institution);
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
