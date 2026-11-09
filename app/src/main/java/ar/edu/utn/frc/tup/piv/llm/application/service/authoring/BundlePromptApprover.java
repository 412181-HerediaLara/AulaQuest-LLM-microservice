package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RubricDetailedPromptPort;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ApprovedDetailedPrompt;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.DimensionDraft;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricBundle;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Aprueba el user prompt de una confirmación como prompt detallado del pack,
 * con la hora del reloj del servicio. */
@Component
@DetailedPromptEnabled
public class BundlePromptApprover {
  /** Prompt detallado del pack en borrador. */
  private final RubricDetailedPromptPort prompts;
  /** Reloj de la aprobación. */
  private final Clock clock;

  /** @param promptsParam prompt detallado
   * @param clockParam reloj del servicio */
  public BundlePromptApprover(RubricDetailedPromptPort promptsParam, Clock clockParam) {
    this.prompts = promptsParam;
    this.clock = clockParam;
  }

  /** {@code GENERATED} si quedó igual a la plantilla; {@code EDITED} si no.
   * @param courseId curso
   * @param packId pack en borrador
   * @param prompt user prompt aceptado
   * @param bundle bundle validado
   * @param actor docente que confirma */
  public void approve(UUID courseId, UUID packId, String prompt, RubricBundle bundle, CallerIdentity actor) {
    String origin = origin(prompt, bundle);
    var approved = new ApprovedDetailedPrompt(packId, prompt, origin, UserPromptBuilder.TEMPLATE_VERSION,
        new ApprovedDetailedPrompt.Approval(actor.delegatedUserId(), Instant.now(clock)));
    if (!prompts.approve(courseId, approved)) {
      throw CatalogCodes.resourceConflict(CatalogCodes.LLM_RESOURCE_NOT_DRAFT,
          "La rúbrica dejó de estar en borrador", "rubric");
    }
  }

  /** {@code GENERATED} si quedó igual a la plantilla; {@code EDITED} si no.
   * @param prompt user prompt aceptado
   * @param bundle bundle validado
   * @return origen del prompt detallado */
  static String origin(String prompt, RubricBundle bundle) {
    List<DimensionDraft> drafts = bundle.dimensions().stream()
        .map(d -> new DimensionDraft(d.key(), d.name(), d.weight(), d.description())).toList();
    return UserPromptBuilder.untouched(prompt, drafts, bundle.goldenCases().size())
        ? ApprovedDetailedPrompt.GENERATED : ApprovedDetailedPrompt.EDITED;
  }
}
