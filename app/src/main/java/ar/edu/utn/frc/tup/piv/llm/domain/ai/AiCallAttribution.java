package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import java.util.UUID;

/** @param domain dominio de la llamada, {@link AiCallDomain#UNATTRIBUTED} si falta
 * @param courseCohortId curso asociado, si lo hay
 * @param userId usuario que originó la llamada, si se conoce
 * @param routingReason motivo del enrutamiento, si se informa
 * @param notebookCreditUsage marca de un turno cosmético del cuaderno
 * @param studentKeyTurn turno con la key del alumno: no es consumo del curso */
public record AiCallAttribution(AiCallDomain domain, UUID courseCohortId, UUID userId, String routingReason,
    boolean notebookCreditUsage, boolean studentKeyTurn) {

  /** Llamada sin atribucion. */
  public static final AiCallAttribution NONE =
      new AiCallAttribution(null, null, null);

  /**
   * Compatible constructor without a routing reason.
   *
   * @param domainParam dominio de la llamada
   * @param courseCohortIdParam curso-cohorte, o {@code null}
   * @param userIdParam usuario que origino la llamada, o {@code null}
   */
  public AiCallAttribution(AiCallDomain domainParam, UUID courseCohortIdParam, UUID userIdParam) {
    this(domainParam, courseCohortIdParam, userIdParam, null);
  }

  /** @param domainParam dominio de la llamada
   * @param courseCohortIdParam curso-cohorte
   * @param userIdParam usuario que originó la llamada
   * @param routingReasonParam motivo del enrutamiento */
  public AiCallAttribution(AiCallDomain domainParam, UUID courseCohortIdParam, UUID userIdParam,
      String routingReasonParam) {
    this(domainParam, courseCohortIdParam, userIdParam, routingReasonParam, false);
  }

  /** @param domainParam dominio de la llamada
   * @param courseCohortIdParam curso-cohorte
   * @param userIdParam usuario que originó la llamada
   * @param routingReasonParam motivo del enrutamiento
   * @param notebookCreditUsageParam marca de un turno cosmético del cuaderno */
  public AiCallAttribution(AiCallDomain domainParam, UUID courseCohortIdParam, UUID userIdParam,
      String routingReasonParam, boolean notebookCreditUsageParam) {
    this(domainParam, courseCohortIdParam, userIdParam, routingReasonParam, notebookCreditUsageParam, false);
  }

  /** Las llamadas auxiliares de un turno con la key del alumno salen por la key
   * de la plataforma, pero no son consumo del curso ni de la organización.
   * @param studentKeyTurnParam si el turno responde con la key del alumno
   * @return la misma atribución con esa marca */
  public AiCallAttribution withStudentKeyTurn(boolean studentKeyTurnParam) {
    return new AiCallAttribution(domain, courseCohortId, userId, routingReason, notebookCreditUsage,
        studentKeyTurnParam);
  }

  /** @param domainParam dominio de la llamada
   * @param courseText curso-cohorte como texto, quiza sin formato UUID
   * @param userText usuario como texto, quiza sin formato UUID
   * @return atribucion en la que un id que no es UUID queda vacio */
  public static AiCallAttribution lenient(
      AiCallDomain domainParam, String courseText, String userText) {
    return new AiCallAttribution(
        domainParam, parseUuid(courseText), parseUuid(userText));
  }

  private static UUID parseUuid(String text) {
    if (text == null || text.isBlank()) {
      return null;
    }
    try {
      return UUID.fromString(text.trim());
    } catch (IllegalArgumentException exception) {
      return null;
    }
  }

  /** Normaliza el dominio ausente. */
  public AiCallAttribution {
    if (domain == null) {
      domain = AiCallDomain.UNATTRIBUTED;
    }
  }
}
