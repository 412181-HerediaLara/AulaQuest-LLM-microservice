package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.EffectiveRubricConfigurationPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.DimensionCustomInput;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/** Resuelve la rúbrica configurada para una evaluación de intento. */
final class ConfiguredEffectiveRubricResolver {
  /** Acceso a la versión institucional y sus overlays. */
  private final EffectiveRubricConfigurationPort rubrics;
  /** Indica si se admiten dimensiones de rúbrica modular. */
  private final BooleanSupplier modularRubricsEnabled;

  ConfiguredEffectiveRubricResolver(
      EffectiveRubricConfigurationPort rubricsParam, BooleanSupplier modularEnabled) {
    this.rubrics = rubricsParam;
    this.modularRubricsEnabled = modularEnabled;
  }

  EffectiveRubric resolve(UUID versionId) {
    String kindStr = rubrics.rubricKindOf(versionId);
    RubricKind kind = RubricKind.MODULAR_CUSTOM.name().equalsIgnoreCase(kindStr)
        ? RubricKind.MODULAR_CUSTOM
        : RubricKind.DEFAULT_INSTITUTIONAL;
    if (kind == RubricKind.MODULAR_CUSTOM && !modularRubricsEnabled.getAsBoolean()) {
      throw new IllegalStateException(
          "las rúbricas modulares están deshabilitadas (llm.evaluation.modular-rubrics.enabled)");
    }
    List<DimensionCustomInput> rawDimensions = rubrics.effectiveDimensions(versionId);
    if (rawDimensions == null || rawDimensions.isEmpty()) {
      var institutional = rubrics.weightsAndPrompts(versionId);
      if (institutional != null && !institutional.isEmpty()) {
        rawDimensions = institutional.stream()
            .map(d -> new DimensionCustomInput(
                d.key().name().toLowerCase(Locale.ROOT), d.label(), d.criterion(), d.anchors(), d.weight()))
            .toList();
      }
    }
    if (rawDimensions == null || rawDimensions.isEmpty()) {
      throw new IllegalArgumentException("La rúbrica no define dimensiones");
    }
    var dimensions = rawDimensions.stream()
        .map(d -> new EffectiveRubricResolver.EffectiveDimension(
            d.key(), d.label(), d.criterion(), d.anchors(), d.weight(),
            kind == RubricKind.MODULAR_CUSTOM
                ? EffectiveRubricResolver.EffectiveDimension.Origin.OVERLAY
                : EffectiveRubricResolver.EffectiveDimension.Origin.INSTITUTIONAL))
        .toList();
    return new EffectiveRubric(versionId, kind, dimensions);
  }
}
