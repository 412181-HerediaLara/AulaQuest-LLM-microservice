package ar.edu.utn.frc.tup.piv.llm.application.service.openanswer;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.GenerationDraftStore;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GeneratorMaterialPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.UntrustedTextScreen;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.DraftStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.ReviewDraft;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.ReviewStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.ReviewedQuestion;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.SourceFragment;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.AnswerOrigin;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.ReferenceKind;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.ReferenceMaterial;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/**
 * Material de referencia de una pregunta abierta (LLM-EP12-H01 · T3). Nunca
 * busca con la respuesta del alumno: usa el fragmento que respaldó la pregunta
 * en el borrador aprobado del generador. Solo material activo de la cohorte y
 * sin instrucciones embebidas; cualquier duda devuelve material vacío.
 */
@Service
public class ReferenceMaterialService {

  /** Detector de instrucciones embebidas en un fragmento del material. */
  private static final UntrustedTextScreen TEXT_SCREEN = new UntrustedTextScreen();

  /** Borradores del generador; solo existen con el generador encendido. */
  private final ObjectProvider<GenerationDraftStore> drafts;

  /** Material activo del curso; solo existe con el generador encendido. */
  private final ObjectProvider<GeneratorMaterialPort> material;

  /** @param draftsParam borradores del generador
   * @param materialParam material activo del curso */
  public ReferenceMaterialService(
      ObjectProvider<GenerationDraftStore> draftsParam,
      ObjectProvider<GeneratorMaterialPort> materialParam) {
    this.drafts = draftsParam;
    this.material = materialParam;
  }

  /** Material contra el que se corrige una respuesta de la cohorte. Sin
   * origen no hay material hasta la búsqueda por enunciado (LLM-EP05-H06).
   * @param courseCohortId cohorte de la ruta del pedido
   * @param origin pregunta generada de la que salió el ítem, si la hay
   * @return el fragmento fuente, o material vacío */
  public ReferenceMaterial referenceFor(UUID courseCohortId, Optional<AnswerOrigin> origin) {
    return origin
        .flatMap(value -> generatorSource(courseCohortId, value))
        .filter(fragment -> isActive(courseCohortId, fragment))
        .filter(fragment -> !TEXT_SCREEN.hasEmbeddedInstructions(fragment.text()))
        .map(fragment ->
            new ReferenceMaterial(ReferenceKind.GENERATOR_SOURCE, List.of(fragment.text())))
        .orElseGet(ReferenceMaterial::none);
  }

  /** Indica si hay de dónde sacar material: los borradores del generador
   * ({@code llm.generator.jobs.enabled}) y su material activo
   * ({@code llm.generator.material.source}). Sin alguno de los dos, toda
   * corrección sale {@code NO_SUPPORT}.
   * @return {@code true} si los dos están disponibles */
  public boolean materialAvailable() {
    return drafts.getIfAvailable() != null && material.getIfAvailable() != null;
  }

  // La versión aprobada más nueva en la que esa posición quedó aprobada: un
  // ítem solo se importa desde un conjunto aprobado.
  private Optional<SourceFragment> generatorSource(UUID courseCohortId, AnswerOrigin origin) {
    GenerationDraftStore store = drafts.getIfAvailable();
    if (store == null) {
      return Optional.empty();
    }
    Optional<ReviewDraft> latest = store.findLatest(courseCohortId, origin.generationRequestId());
    if (latest.isEmpty()) {
      return Optional.empty();
    }
    for (int version = latest.get().version(); version >= 1; version--) {
      Optional<ReviewDraft> draft = version == latest.get().version()
          ? latest
          : store.findByVersion(courseCohortId, origin.generationRequestId(), version);
      Optional<SourceFragment> source =
          draft.flatMap(value -> approvedSource(value, origin.position()));
      if (source.isPresent()) {
        return source;
      }
    }
    return Optional.empty();
  }

  private static Optional<SourceFragment> approvedSource(ReviewDraft draft, int position) {
    if (draft.status() != DraftStatus.APPROVED) {
      return Optional.empty();
    }
    return draft.questions().stream()
        .filter(question -> question.position() == position)
        .filter(question -> question.reviewStatus() == ReviewStatus.APPROVED)
        .map(ReviewedQuestion::source)
        .filter(source -> source.text() != null && !source.text().isBlank())
        .findFirst();
  }

  private boolean isActive(UUID courseCohortId, SourceFragment fragment) {
    GeneratorMaterialPort port = material.getIfAvailable();
    return port != null
        && !port.activeDocuments(courseCohortId, Set.of(fragment.documentId())).isEmpty();
  }
}
