package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseGoldenSetService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseRubricPackService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseRubricPackService.PackVersion;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricAuthoringOrigin;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricBundle;
import java.util.Map;
import java.util.UUID;

/** Guarda el pack de una confirmación: familia nueva (sin nombre ni contenido
 * repetido) o versión siguiente de la familia de la base, sin más reglas. */
final class BundlePacks {
  /** Clave del nombre en el detalle del error. */
  private static final String NAME = "name";
  /** Largo máximo del nombre de un golden set. */
  private static final int MAX_GOLDEN_SET_NAME = 160;

  private BundlePacks() {
  }

  /** Guarda el pack como familia nueva o como versión siguiente de la base.
   * @param stores packs y golden sets del curso
   * @param courseId curso
   * @param content nombre, base y bundle validado
   * @param actor docente
   * @return el pack en borrador y el nombre de su golden set */
  static Saved save(Stores stores, UUID courseId, Content content, CallerIdentity actor) {
    return content.baseVersionId() == null ? fresh(stores.packs(), courseId, content, actor)
        : next(stores, courseId, content, actor);
  }

  private static Saved fresh(CourseRubricPackService packs, UUID courseId, Content content, CallerIdentity actor) {
    // El nombre se compara contra las familias activas, no contra las versiones:
    // una versión vieja conserva su nombre después de un rename.
    if (packs.nameTaken(courseId, content.name())) {
      throw new CodedException(CatalogCodes.LLM_RUBRIC_NAME_TAKEN,
          "Ya hay una rúbrica del curso con ese nombre", Map.<String, Object>of(NAME, content.name()));
    }
    var existing = packs.list(courseId);
    // Solo a mano: con IA el pedido ya era válido antes de esta regla
    // y debe seguir siéndolo.
    if (content.bundle().provenance() != null
        && content.bundle().provenance().origin() == RubricAuthoringOrigin.MANUAL) {
      RubricContentPrint.sameAs(existing, content.bundle()).ifPresent(same -> {
        throw new CodedException(CatalogCodes.LLM_RUBRIC_DUPLICATE_CONTENT,
            "Los criterios y niveles son iguales a los de otra rúbrica del curso",
            Map.<String, Object>of("family_id", same.familyId(), "rubric_version_id", same.id(), NAME, same.name(),
                "version", same.version()));
      });
    }
    var pack = packs.create(courseId, BundleResources.pack(content.name(), content.bundle()), actor);
    return new Saved(pack, content.name());
  }

  private static Saved next(Stores stores, UUID courseId, Content content, CallerIdentity actor) {
    var packs = stores.packs();
    // La base debe existir en el curso (404); nextVersion trabaja sobre su familia.
    PackVersion base = packs.get(courseId, content.baseVersionId());
    // Una versión sin ningún cambio (criterios, niveles ni casos) repite la base.
    if (BundleBaseComparison.isSameAsBase(stores.goldenSets(), courseId, base, content.bundle())) {
      throw new CodedException(CatalogCodes.LLM_RUBRIC_VERSION_UNCHANGED,
          "La versión nueva es igual a la base: cambiá criterios, niveles o casos",
          Map.<String, Object>of("rubric_version_id", base.id(), NAME, base.name(), "version", base.version()));
    }
    // El borrador trae el nombre actual de la familia, que pudo cambiar
    // después de publicar la base.
    PackVersion draft = packs.nextVersion(courseId, content.baseVersionId(), actor);
    if (content.name() != null && !content.name().equals(draft.name())) {
      throw CatalogCodes.unprocessable("La versión siguiente conserva el nombre de la rúbrica", "rubric_name",
          CatalogCodes.VALIDATION_INVALID_VALUE, Map.of("name", draft.name()));
    }
    PackVersion pack = packs.update(courseId, draft.id(), draft.revision(),
        BundleResources.pack(draft.name(), content.bundle()), actor);
    return new Saved(pack, goldenSetName(draft.name(), pack.version()));
  }

  private static String goldenSetName(String rubricName, int version) {
    String suffix = " · v" + version;
    int room = MAX_GOLDEN_SET_NAME - suffix.length();
    return (rubricName.length() > room ? rubricName.substring(0, room) : rubricName) + suffix;
  }

  /** Servicios donde se guarda.
   * @param packs packs del curso
   * @param goldenSets golden sets del curso */
  record Stores(CourseRubricPackService packs, CourseGoldenSetService goldenSets) { }

  /** Lo que se guarda en una confirmación.
   * @param name nombre recortado, o {@code null} con base
   * @param baseVersionId versión de la que se parte, o {@code null}
   * @param bundle bundle validado */
  record Content(String name, UUID baseVersionId, RubricBundle bundle) { }

  /** Resultado de guardar el pack.
   * @param pack pack en borrador
   * @param goldenSetName nombre del golden set que lo acompaña */
  record Saved(PackVersion pack, String goldenSetName) { }
}
