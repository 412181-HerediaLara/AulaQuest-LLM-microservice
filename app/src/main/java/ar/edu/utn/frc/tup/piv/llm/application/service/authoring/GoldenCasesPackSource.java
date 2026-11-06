package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InstitutionalRubricPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseRubricPackService;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.PlatformAuthoringScope;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** De dónde sale la rúbrica publicada para la que se arman casos de prueba:
 * del pack del curso o, con el alcance de plataforma, de la plantilla
 * institucional. */
@Component
@DetailedPromptEnabled
public class GoldenCasesPackSource {
  /** Packs de rúbrica del curso. */
  private final CourseRubricPackService packs;
  /** Plantillas institucionales. */
  private final InstitutionalRubricPort templates;

  /** @param packsParam packs del curso
   * @param templatesParam plantillas institucionales */
  public GoldenCasesPackSource(CourseRubricPackService packsParam, InstitutionalRubricPort templatesParam) {
    this.packs = packsParam;
    this.templates = templatesParam;
  }

  /** @param courseId curso, o el alcance de plataforma del admin
   * @param versionId versión pedida
   * @return la rúbrica, si es del curso (o institucional) y está publicada */
  GoldenCasesPack published(UUID courseId, UUID versionId) {
    if (!PlatformAuthoringScope.isPlatform(courseId)) {
      return GoldenCasesPack.published(packs, courseId, versionId);
    }
    return templates.publishedDimensions(versionId).map(dimensions -> new GoldenCasesPack(versionId, dimensions))
        .orElseThrow(() -> CatalogCodes.resourceConflict(CatalogCodes.LLM_VERSION_SOURCE_NOT_PUBLISHED,
            "Solo una plantilla institucional publicada puede recibir casos de prueba nuevos", "rubricTemplate"));
  }
}
