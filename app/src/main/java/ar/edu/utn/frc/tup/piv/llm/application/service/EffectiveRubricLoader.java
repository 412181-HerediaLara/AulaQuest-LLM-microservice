package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.EffectiveRubricConfigurationPort;
import java.util.Locale;
import java.util.UUID;

/** Arma la rúbrica efectiva de una versión: su clase y sus dimensiones, con
 * las anclas y pesos, desde la configuración o, si la versión no define
 * dimensiones propias, desde la plantilla institucional. */
final class EffectiveRubricLoader {
  /** Repositorio de rúbricas, de donde se toman pesos y prompts. */
  private final EffectiveRubricConfigurationPort rubrics;

  /** @param rubricsParam repositorio de rúbricas */
  EffectiveRubricLoader(EffectiveRubricConfigurationPort rubricsParam) {
    this.rubrics = rubricsParam;
  }

  /** @param versionId versión de rúbrica
   * @return su rúbrica efectiva
   * @throws IllegalArgumentException si la versión no define dimensiones */
  EffectiveRubric load(UUID versionId) {
    String kindStr = rubrics.rubricKindOf(versionId);
    RubricKind kind = RubricKind.MODULAR_CUSTOM.name().equalsIgnoreCase(kindStr)
        ? RubricKind.MODULAR_CUSTOM
        : RubricKind.DEFAULT_INSTITUTIONAL;
    var rawDimensions = rubrics.effectiveDimensions(versionId);
    if (rawDimensions == null || rawDimensions.isEmpty()) {
      var institutional = rubrics.weightsAndPrompts(versionId);
      if (institutional != null && !institutional.isEmpty()) {
        rawDimensions = institutional.stream()
            .map(d -> new RubricDraftService.DimensionCustomInput(
                d.key().name().toLowerCase(Locale.ROOT),
                d.label(),
                d.criterion(),
                d.anchors(),
                d.weight()))
            .toList();
      }
    }
    if (rawDimensions == null || rawDimensions.isEmpty()) {
      throw new IllegalArgumentException("La rúbrica no define dimensiones");
    }
    var dimensions = rawDimensions.stream()
        .map(d -> new EffectiveRubricResolver.EffectiveDimension(
            d.key(),
            d.label(),
            d.criterion(),
            d.anchors(),
            d.weight(),
            kind == RubricKind.MODULAR_CUSTOM
                ? EffectiveRubricResolver.EffectiveDimension.Origin.OVERLAY
                : EffectiveRubricResolver.EffectiveDimension.Origin.INSTITUTIONAL))
        .toList();
    return new EffectiveRubric(versionId, kind, dimensions);
  }

}
