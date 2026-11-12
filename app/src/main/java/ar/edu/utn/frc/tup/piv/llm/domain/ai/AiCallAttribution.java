package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import java.util.UUID;

/** Atribucion opcional de una llamada de IA: dominio, curso y usuario.
 * Todo es opcional para no romper a quien todavia no lo informa.
 * @param domain dominio; nulo equivale a {@link AiCallDomain#UNATTRIBUTED}
 * @param courseCohortId curso-cohorte, o {@code null} si no hay curso
 * @param userId usuario que origino la llamada, o {@code null} */
public record AiCallAttribution(
    AiCallDomain domain, UUID courseCohortId, UUID userId, String routingReason) {

  /** Compatible constructor without a routing reason. */
  public AiCallAttribution(AiCallDomain domain, UUID courseCohortId, UUID userId) {
    this(domain, courseCohortId, userId, null);
  }

  /** Llamada sin atribucion. */
  public static final AiCallAttribution NONE =
      new AiCallAttribution(null, null, null);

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
