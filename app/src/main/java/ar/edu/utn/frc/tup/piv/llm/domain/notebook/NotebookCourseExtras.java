package ar.edu.utn.frc.tup.piv.llm.domain.notebook;

/** Lo demás que fija el docente; un campo en {@code null} sigue a la institución.
 * @param resetDay día del reinicio (ver {@link ResetSchedule})
 * @param resetMinuteOfDay minuto del día del reinicio
 * @param notebookEnabled si el cuaderno está disponible en el curso
 * @param studentKeyEnabled si el alumno puede usar su propia key
 * @param questionPriceCredits precio por pregunta con la key del docente */
public record NotebookCourseExtras(Integer resetDay, Integer resetMinuteOfDay, Boolean notebookEnabled,
    Boolean studentKeyEnabled, Integer questionPriceCredits) {
  /** Sin nada fijado. */
  public static final NotebookCourseExtras NONE = new NotebookCourseExtras(null, null, null, null, null);

  /** Exige valores en rango cuando se fijan. */
  public NotebookCourseExtras {
    if (resetMinuteOfDay != null && (resetMinuteOfDay < 0 || resetMinuteOfDay >= ResetSchedule.MINUTES_PER_DAY)
        || questionPriceCredits != null && questionPriceCredits < 0) {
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

  /** @param teacherKey si el curso responde con la key del docente
   * @param institutionPrice precio de la institución
   * @return precio por pregunta; con la key del docente, el suyo (sin fijar, 0) */
  public long priceCredits(boolean teacherKey, long institutionPrice) {
    if (!teacherKey) {
      return institutionPrice;
    }
    return questionPriceCredits == null ? 0 : questionPriceCredits;
  }

  /** @param institution reinicio de la institución
   * @param period período que rige en el curso
   * @return cuándo se reinicia en el curso: lo no fijado sigue a la institución,
   *     y el día de la institución solo si el período es el mismo */
  public ResetSchedule schedule(ResetSchedule institution, InteractionPeriod period) {
    int minute = resetMinuteOfDay != null ? resetMinuteOfDay : institution.minuteOfDay();
    int day;
    if (resetDay != null && ResetSchedule.validDay(period, resetDay)) {
      day = resetDay;
    } else {
      day = period == institution.period() ? institution.day() : ResetSchedule.standardDay(period);
    }
    return new ResetSchedule(period, day, minute);
  }
}
