package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

/** Prompt detallado que el docente aprobó para una versión de rúbrica.
 * @param rubricVersionId versión de rúbrica
 * @param detailedPrompt texto aprobado
 * @param origin GENERATED si quedó como lo propuso el asistente, EDITED si no
 * @param generatorVersion plantilla del borrador de origen, o {@code null}
 * @param approval quién y cuándo lo aprobó */
public record ApprovedDetailedPrompt(
    UUID rubricVersionId, String detailedPrompt, String origin, String generatorVersion, Approval approval) {
  /** Origen del texto tal como lo propuso el asistente. */
  public static final String GENERATED = "GENERATED";
  /** Origen del texto cambiado por el docente. */
  public static final String EDITED = "EDITED";
  /** Orígenes admitidos. */
  private static final Set<String> ORIGINS = Set.of(GENERATED, EDITED);

  /** Exige texto acotado, origen conocido y fecha de aprobación. */
  public ApprovedDetailedPrompt {
    if (detailedPrompt == null || detailedPrompt.isBlank()
        || detailedPrompt.length() > PromptDraftResult.MAX_DETAILED_PROMPT) {
      throw new IllegalArgumentException("detailed_prompt must have 1 to 12000 characters");
    }
    if (!ORIGINS.contains(origin) || approval == null || approval.approvedAt() == null) {
      throw new IllegalArgumentException("an approved prompt needs its origin and approval time");
    }
  }

  /** @param approvedBy usuario que lo aprobó, o {@code null} si fue un servicio
   * @param approvedAt cuándo */
  public record Approval(UUID approvedBy, Instant approvedAt) { }
}
