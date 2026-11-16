package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import com.fasterxml.jackson.annotation.JsonInclude;

// Un record para los diez avisos: cada tipo llena sus variables y el
// resto no viaja (NON_NULL). Snake_case al serializar; sin datos de alumnos.
// Variables de la adenda §6, ya redactadas: recipientUserId (destinatario),
// courseName (hoy no se manda, C18), functionName, suspendedUntilLabel,
// newModeLabel, effectiveDateLabel, reasonLabel, dateLabel, capAmountUsd,
// capPeriodLabel y pendingCount.
@JsonInclude(JsonInclude.Include.NON_NULL)
public record TeacherNoticePayload(String recipientUserId, String courseName, String functionName,
    String suspendedUntilLabel, String newModeLabel, String effectiveDateLabel, String reasonLabel,
    String dateLabel, String capAmountUsd, String capPeriodLabel, Integer pendingCount) {

  /** @param recipient destinatario
   * @return un cuerpo con solo el destinatario, para ir sumando variables */
  static TeacherNoticePayload to(String recipient) {
    return new TeacherNoticePayload(recipient, null, null, null, null, null, null, null, null, null, null);
  }

  /** @param value nombre de la función
   * @return copia con la función */
  TeacherNoticePayload function(String value) {
    return new TeacherNoticePayload(recipientUserId, courseName, value, suspendedUntilLabel, newModeLabel,
        effectiveDateLabel, reasonLabel, dateLabel, capAmountUsd, capPeriodLabel, pendingCount);
  }

  /** @param value fin de la suspensión
   * @return copia con la fecha */
  TeacherNoticePayload suspendedUntil(String value) {
    return new TeacherNoticePayload(recipientUserId, courseName, functionName, value, newModeLabel,
        effectiveDateLabel, reasonLabel, dateLabel, capAmountUsd, capPeriodLabel, pendingCount);
  }

  /** @param mode modo nuevo
   * @param effective fecha efectiva, o {@code null}
   * @return copia con el modo y la fecha */
  TeacherNoticePayload mode(String mode, String effective) {
    return new TeacherNoticePayload(recipientUserId, courseName, functionName, suspendedUntilLabel, mode,
        effective, reasonLabel, dateLabel, capAmountUsd, capPeriodLabel, pendingCount);
  }

  /** @param value motivo de la baja
   * @return copia con el motivo */
  TeacherNoticePayload reason(String value) {
    return new TeacherNoticePayload(recipientUserId, courseName, functionName, suspendedUntilLabel, newModeLabel,
        effectiveDateLabel, value, dateLabel, capAmountUsd, capPeriodLabel, pendingCount);
  }

  /** @param value día del uso
   * @return copia con el día */
  TeacherNoticePayload date(String value) {
    return new TeacherNoticePayload(recipientUserId, courseName, functionName, suspendedUntilLabel, newModeLabel,
        effectiveDateLabel, reasonLabel, value, capAmountUsd, capPeriodLabel, pendingCount);
  }

  /** @param amount monto del tope
   * @param period período del tope
   * @return copia con el tope */
  TeacherNoticePayload cap(String amount, String period) {
    return new TeacherNoticePayload(recipientUserId, courseName, functionName, suspendedUntilLabel, newModeLabel,
        effectiveDateLabel, reasonLabel, dateLabel, amount, period, pendingCount);
  }

  /** @param count correcciones que pasan a manual
   * @return copia con la cantidad */
  TeacherNoticePayload pending(int count) {
    return new TeacherNoticePayload(recipientUserId, courseName, functionName, suspendedUntilLabel, newModeLabel,
        effectiveDateLabel, reasonLabel, dateLabel, capAmountUsd, capPeriodLabel, count);
  }
}
