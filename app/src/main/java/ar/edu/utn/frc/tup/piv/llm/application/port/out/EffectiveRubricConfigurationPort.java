package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.DimensionCustomInput;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.DimensionInput;
import java.util.List;
import java.util.UUID;

/** Reads configured rubric dimensions for evaluation. */
public interface EffectiveRubricConfigurationPort {
  /** Returns the kind of rubric version used for evaluation.
   * @param versionId rubric version to inspect
   * @return configured rubric kind */
  String rubricKindOf(UUID versionId);

  /** Returns custom dimensions after applying rubric inheritance.
   * @param versionId rubric version to resolve
   * @return effective custom dimensions */
  List<DimensionCustomInput> effectiveDimensions(UUID versionId);

  /** Returns custom dimensions configured for a challenge overlay.
   * @param versionId overlay version to resolve
   * @return custom dimensions in configured order */
  List<DimensionCustomInput> challengeCustomDimensions(UUID versionId);

  /** Returns effective dimension weights and prompts.
   * @param versionId rubric version to resolve
   * @return effective dimensions with weights and prompts */
  List<DimensionInput> weightsAndPrompts(UUID versionId);
}
