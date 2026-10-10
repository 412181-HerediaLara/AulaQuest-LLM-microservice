package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import java.util.UUID;

/** Atribucion opcional de una llamada de IA: dominio, curso y usuario.
 * Todo es opcional para no romper a quien todavia no lo informa.
 * @param domain dominio; nulo equivale a {@link AiCallDomain#UNATTRIBUTED}
 * @param courseCohortId curso-cohorte, o {@code null} si no hay curso
 * @param userId usuario que origino la llamada, o {@code null} */
public record AiCallAttribution(
    AiCallDomain domain, UUID courseCohortId, UUID userId) {

  /** Llamada sin atribucion. */
  public static final AiCallAttribution NONE =
      new AiCallAttribution(null, null, null);

  /** Normaliza el dominio ausente. */
  public AiCallAttribution {
    if (domain == null) {
      domain = AiCallDomain.UNATTRIBUTED;
    }
  }
}
