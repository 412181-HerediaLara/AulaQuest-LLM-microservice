package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.EffectiveRubricConfigurationPort;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Resuelve el perfil efectivo de un desafío. En el Slice 1 el overlay de
 * desafío es el conjunto efectivo completo (N dimensiones que suman 100); el
 * baseline del curso queda como referencia de origen, sin combinarse. */
@Component
public class EffectiveRubricResolver {
  /** Repositorio de versiones de rúbrica, de donde se toman las dimensiones
   * custom del overlay. */
  private final EffectiveRubricConfigurationPort rubrics;

  /** @param rubricsParam repositorio de versiones de rúbrica */
  public EffectiveRubricResolver(EffectiveRubricConfigurationPort rubricsParam) {
    this.rubrics = rubricsParam;
  }

  /** Devuelve el perfil efectivo de un overlay de desafío.
   * @param baselineVersionId ID del baseline del curso (referencia de origen)
   * @param overlayVersionId ID de la versión del overlay de desafío (conjunto
   * @return Lista de dimensiones efectivas del overlay */
  public List<EffectiveDimension> resolve(UUID baselineVersionId, UUID overlayVersionId) {
    return rubrics.challengeCustomDimensions(overlayVersionId).stream()
        .map(
            d ->
                new EffectiveDimension(
                    d.key(),
                    d.label(),
                    d.criterion(),
                    d.anchors(),
                    d.weight(),
                    EffectiveDimension.Origin.OVERLAY))
        .toList();
  }

  public record EffectiveDimension(
      String key,
      String label,
      String criterion,
      RubricDraftService.Anchors anchors,
      BigDecimal weight,
      Origin origin) {
    /** De dónde viene una dimensión efectiva. */
    public enum Origin {
      /** La dimensión viene del overlay de desafío. */
      OVERLAY,
      /** La dimensión es una de las cinco institucionales, por rubric_dimension_v2. */
      INSTITUTIONAL
    }
  }
}
