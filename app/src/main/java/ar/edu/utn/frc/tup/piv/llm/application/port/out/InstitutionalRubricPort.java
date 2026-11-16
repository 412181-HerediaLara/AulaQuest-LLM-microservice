package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.DimensionCustomInput;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ApprovedDetailedPrompt;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Plantillas institucionales de 1..N dimensiones que arma el admin. */
public interface InstitutionalRubricPort {
  /** Toma un candado por nombre hasta el fin de la transacción, así dos pedidos
   * con el mismo nombre no crean la familia a la vez.
   * @param name nombre a revisar
   * @return si ya hay una familia institucional activa con ese nombre */
  boolean nameTaken(String name);

  /** @param content nombre de la familia nueva, user prompt y dimensiones
   * @param actorId admin que la crea
   * @return la versión 1, ya publicada */
  Saved createPublished(Content content, UUID actorId);

  /** Crea la familia institucional nueva con la versión 1 en borrador: no es visible para los cursos hasta
   * publicarse.
   * @param content nombre de la familia nueva, user prompt y dimensiones
   * @param actorId admin que la crea
   * @return la versión 1, en borrador */
  Saved createDraft(Content content, UUID actorId);

  /** @param baseVersionId versión institucional publicada de la que se parte
   * @param content user prompt y dimensiones; el nombre es el de la familia
   * @param actorId admin que la crea
   * @return la versión siguiente publicada; vacío si la base no lo es */
  Optional<Saved> createNextPublished(UUID baseVersionId, Content content, UUID actorId);

  /** @param versionId versión a buscar
   * @return las claves de una plantilla institucional publicada */
  Optional<List<String>> publishedKeys(UUID versionId);

  /** @param versionId versión a buscar
   * @return las dimensiones completas de una plantilla institucional publicada */
  Optional<List<DimensionCustomInput>> publishedDimensions(UUID versionId);

  /** @param versionId versión a buscar
   * @return el nombre de la familia de una plantilla institucional publicada */
  Optional<String> publishedName(UUID versionId);

  /** @param versionId versión institucional vigente, en cualquier estado
   * @return su prompt aprobado o, si no lo tiene, su user prompt no vacío */
  Optional<PromptView> findPrompt(UUID versionId);

  /** Contenido de una versión.
   * @param name nombre; se ignora en la versión siguiente
   * @param userPrompt user prompt aceptado, o vacío
   * @param dimensions dimensiones, en orden
   * @param detailed prompt detallado que aprueba el admin, o {@code null} */
  record Content(String name, String userPrompt, List<DimensionCustomInput> dimensions, Detailed detailed) { }

  /** Prompt que se muestra al editar una plantilla.
   * @param versionId versión de plantilla
   * @param text prompt aprobado o, sin él, user prompt
   * @param approved aprobación del texto, o {@code null} si es el user prompt */
  record PromptView(UUID versionId, String text, ApprovedDetailedPrompt approved) { }

  /** Prompt detallado que aprueba el admin; quién lo aprueba es quien guarda.
   * @param origin GENERATED o EDITED
   * @param generatorVersion plantilla del borrador de origen, o {@code null}
   * @param approvedAt cuándo lo aprobó */
  record Detailed(String origin, String generatorVersion, Instant approvedAt) { }

  /** Plantilla guardada.
   * @param id versión
   * @param name nombre de la familia
   * @param version número de versión */
  record Saved(UUID id, String name, int version) { }
}
