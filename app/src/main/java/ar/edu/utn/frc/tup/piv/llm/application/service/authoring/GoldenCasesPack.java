package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseRubricPackService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.Anchor;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.DimensionCustomInput;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.DimensionDraft;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricAnchor;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricAnchors;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricDimensionSpec;
import java.util.List;
import java.util.UUID;

/** La rúbrica publicada del curso para la que se arman casos de prueba: de
 * ella salen las claves, el prompt por defecto y las dimensiones del pedido.
 * @param id versión publicada de la rúbrica
 * @param dimensions dimensiones con sus tres niveles */
record GoldenCasesPack(UUID id, List<DimensionCustomInput> dimensions) {
  /** Estado que admite casos nuevos. */
  private static final String PUBLISHED = "PUBLISHED";

  /** @param packs packs del curso
   * @param courseId curso propietario
   * @param versionId versión pedida
   * @return la rúbrica, si es del curso y está publicada */
  static GoldenCasesPack published(CourseRubricPackService packs, UUID courseId, UUID versionId) {
    var pack = packs.get(courseId, versionId);
    if (!PUBLISHED.equals(pack.state())) {
      throw CatalogCodes.resourceConflict(CatalogCodes.LLM_VERSION_SOURCE_NOT_PUBLISHED,
          "Solo una rúbrica publicada puede recibir casos de prueba nuevos", "rubricPack");
    }
    return new GoldenCasesPack(pack.id(), pack.dimensions());
  }

  /** @return las claves de las dimensiones, en orden */
  List<String> keys() {
    return dimensions.stream().map(DimensionCustomInput::key).toList();
  }

  /** @return las dimensiones completas, para armar el pedido a la IA
   * @throws ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException
   *   422 si alguna no cumple los límites del asistente */
  List<RubricDimensionSpec> specs() {
    try {
      return dimensions.stream().map(d -> new DimensionDraft(d.key(), d.label(), d.weight(), d.criterion())
          .withAnchors(new RubricAnchors(anchor(d.anchors().low()), anchor(d.anchors().medium()),
              anchor(d.anchors().high())))).toList();
    } catch (IllegalArgumentException invalid) {
      throw CatalogCodes.unprocessable(invalid);
    }
  }

  private static RubricAnchor anchor(Anchor source) {
    return new RubricAnchor(source.behavior(), source.referenceScore(), source.example());
  }
}
