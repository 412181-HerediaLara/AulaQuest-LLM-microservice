package ar.edu.utn.frc.tup.piv.llm.application.service.openanswer;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiModePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GenerationDraftStore;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GeneratorMaterialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.OpenAnswerMaterialSearchPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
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

// Sin origin, búsqueda por enunciado (STATEMENT_SEARCH, registro 2026-10-23):
// vectorial solo con el camino con IA encendido y el curso con IA confirmada;
// si no, léxica, sin ningún modelo (registro 2026-10-20).
/**
 * Material de referencia de una pregunta abierta (LLM-EP12-H01 · T3). Nunca
 * busca con la respuesta del alumno: con origin, el fragmento que respaldó la
 * pregunta en el borrador aprobado del generador. Solo material activo de la
 * cohorte y sin instrucciones embebidas; cualquier duda devuelve vacío.
 */
@Service
public class ReferenceMaterialService {

  /** Detector de instrucciones embebidas en un fragmento del material. */
  private static final UntrustedTextScreen TEXT_SCREEN = new UntrustedTextScreen();

  /** Borradores del generador; solo existen con el generador encendido. */
  private final ObjectProvider<GenerationDraftStore> drafts;

  /** Material activo del curso; solo existe con el generador encendido. */
  private final ObjectProvider<GeneratorMaterialPort> material;

  /** Búsqueda por enunciado en el RAG; solo existe con el corrector encendido. */
  private final ObjectProvider<OpenAnswerMaterialSearchPort> search;

  /** Modo de IA del curso, para decidir si se puede vectorizar. */
  private final ObjectProvider<CourseAiModePort> modes;

  /** Interruptor del camino con IA: apagado, no se vectoriza. */
  private final ObjectProvider<OpenAnswerAiProperties> ai;

  /** @param draftsParam borradores del generador
   * @param materialParam material activo del curso
   * @param searchParam búsqueda por enunciado en el RAG
   * @param modesParam modo de IA del curso
   * @param aiParam configuración del camino con IA */
  public ReferenceMaterialService(
      ObjectProvider<GenerationDraftStore> draftsParam,
      ObjectProvider<GeneratorMaterialPort> materialParam,
      ObjectProvider<OpenAnswerMaterialSearchPort> searchParam,
      ObjectProvider<CourseAiModePort> modesParam,
      ObjectProvider<OpenAnswerAiProperties> aiParam) {
    this.drafts = draftsParam;
    this.material = materialParam;
    this.search = searchParam;
    this.modes = modesParam;
    this.ai = aiParam;
  }

  // Con origin, el fragmento fuente del generador; si ese origen no sirve,
  // vacío (no revela si existe en otro curso). Sin origin, por enunciado.
  /** Material contra el que se corrige una respuesta de la cohorte.
   * @param courseCohortId cohorte de la ruta del pedido
   * @param origin pregunta generada de la que salió el ítem, si la hay
   * @param statement enunciado de la pregunta, para buscar sin origin
   * @return el material encontrado, o material vacío */
  public ReferenceMaterial referenceFor(
      UUID courseCohortId, Optional<AnswerOrigin> origin, String statement) {
    return referenceFor(courseCohortId, origin, statement, true);
  }

  /** Igual, pero con la IA apagada en la pregunta la búsqueda es léxica.
   * @param courseCohortId cohorte de la ruta del pedido
   * @param origin pregunta generada de la que salió el ítem, si la hay
   * @param statement enunciado de la pregunta, para buscar sin origin
   * @param aiRequested false si el docente apagó la IA en la pregunta
   * @return el material encontrado, o material vacío */
  public ReferenceMaterial referenceFor(
      UUID courseCohortId, Optional<AnswerOrigin> origin, String statement, boolean aiRequested) {
    if (origin.isEmpty()) {
      return byStatement(courseCohortId, statement, aiRequested);
    }
    return origin
        .flatMap(value -> generatorSource(courseCohortId, value))
        .filter(fragment -> isActive(courseCohortId, fragment))
        .filter(fragment -> !TEXT_SCREEN.hasEmbeddedInstructions(fragment.text()))
        .map(fragment ->
            new ReferenceMaterial(ReferenceKind.GENERATOR_SOURCE, List.of(fragment.text())))
        .orElseGet(ReferenceMaterial::none);
  }

  private ReferenceMaterial byStatement(UUID courseCohortId, String statement, boolean aiRequested) {
    OpenAnswerMaterialSearchPort port = search.getIfAvailable();
    if (port == null) {
      return ReferenceMaterial.none();
    }
    List<String> fragments = port.searchByStatement(
        courseCohortId, statement, aiRequested && vectorAllowed(courseCohortId));
    return fragments.isEmpty()
        ? ReferenceMaterial.none()
        : new ReferenceMaterial(ReferenceKind.STATEMENT_SEARCH, fragments);
  }

  // Vectorizar es usar un modelo: solo con el camino con IA encendido y el
  // curso con IA confirmada. Sin IA o sin dato del curso, búsqueda léxica.
  private boolean vectorAllowed(UUID courseCohortId) {
    OpenAnswerAiProperties properties = ai.getIfAvailable();
    CourseAiModePort port = modes.getIfAvailable();
    return properties != null && properties.enabled() && port != null
        && port.modeOf(courseCohortId) == CourseAiMode.AI_ENABLED;
  }

  /** Indica si hay material para las preguntas con origin: los borradores del
   * generador ({@code llm.generator.jobs.enabled}) y su material activo
   * ({@code llm.generator.material.source}). Sin alguno de los dos, esas
   * preguntas salen {@code NO_SUPPORT}; las demás buscan por enunciado.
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
