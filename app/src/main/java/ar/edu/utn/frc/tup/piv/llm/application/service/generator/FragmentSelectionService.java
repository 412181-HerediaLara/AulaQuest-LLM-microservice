package ar.edu.utn.frc.tup.piv.llm.application.service.generator;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.GeneratorMaterialPort;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.CoverageFragmentSelector;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.DocumentCandidates;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.DocumentRange;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.ExamPlan;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationRequestValidator;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.InvalidGenerationRequestException;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.MaterialDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.MaterialScope;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.QuestionAssignment;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.SourceFragment;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Lee el material por el puerto del generador y asigna un fragmento a cada
 * lugar del plan. Solo usa documentos activos de la cohorte, páginas del
 * rango y fragmentos no usados antes; si un documento no está disponible
 * falla con InvalidGenerationRequestException y, si el material no alcanza,
 * con InsufficientMaterialException.
 */
public final class FragmentSelectionService {

  /** Lectura del material. */
  private final GeneratorMaterialPort material;
  /** Validador del pedido. */
  private final GenerationRequestValidator validator;
  /** Si se descartan portada e índice cuando alcanza el material. */
  private final boolean coverFilterEnabled;
  /** Mínimo de palabras de contenido para no ser de bajo contenido. */
  private final int minInformativeWords;

  /**
   * Crea el servicio.
   *
   * @param materialParam puerto de lectura del material
   * @param validatorParam validador del pedido
   */
  public FragmentSelectionService(
      GeneratorMaterialPort materialParam, GenerationRequestValidator validatorParam) {
    this(materialParam, validatorParam, true, 25);
  }

  /**
   * Crea el servicio con el filtro de material de bajo contenido.
   *
   * @param materialParam puerto de lectura del material
   * @param validatorParam validador del pedido
   * @param coverFilterEnabled si se descartan portada e índice cuando alcanza el material
   * @param minInformativeWords mínimo de palabras de contenido
   */
  public FragmentSelectionService(
      GeneratorMaterialPort materialParam, GenerationRequestValidator validatorParam,
      boolean coverFilterEnabled, int minInformativeWords) {
    this.material = materialParam;
    this.validator = validatorParam;
    this.coverFilterEnabled = coverFilterEnabled;
    this.minInformativeWords = Math.max(1, minInformativeWords);
  }

  /** Asigna un fragmento a cada lugar del plan.
   * @param courseCohortId curso-cohorte del pedido
   * @param scope documentos, páginas y tema de foco elegidos
   * @param plan plan del parcial
   * @param seed semilla del sorteo de qué fragmento ocupa cada lugar
   * @return una asignación por lugar del plan */
  public List<QuestionAssignment> select(
      UUID courseCohortId, MaterialScope scope, ExamPlan plan, long seed) {
    validator.validateScope(scope);
    List<UUID> requested = scope.documents().stream().map(DocumentRange::documentId).toList();
    Map<UUID, MaterialDocument> active =
        material.activeDocuments(courseCohortId, requested).stream()
            .collect(Collectors.toMap(MaterialDocument::id, Function.identity(), (a, b) -> a));
    checkAvailability(scope, active);
    Set<UUID> used = material.usedFragmentIds(courseCohortId);
    List<DocumentCandidates> candidates =
        scope.documents().stream()
            .map(range -> candidatesOf(courseCohortId, range, active.get(range.documentId()), used))
            .toList();
    return CoverageFragmentSelector.select(
        candidates, scope.focusTopic(), plan, seed, coverFilterEnabled, minInformativeWords);
  }

  private static void checkAvailability(MaterialScope scope, Map<UUID, MaterialDocument> active) {
    List<String> violations =
        scope.documents().stream()
            .map(range -> violationOf(range, active.get(range.documentId())))
            .filter(Objects::nonNull)
            .toList();
    if (!violations.isEmpty()) {
      throw new InvalidGenerationRequestException(violations);
    }
  }

  private static String violationOf(DocumentRange range, MaterialDocument document) {
    if (document == null) {
      return "El documento " + range.documentId() + " no está disponible en el curso";
    }
    if (firstPage(range) > document.pageCount() || lastPage(range, document) > document.pageCount()) {
      return "El rango de páginas no existe en el documento " + document.name();
    }
    return null;
  }

  private DocumentCandidates candidatesOf(
      UUID courseCohortId, DocumentRange range, MaterialDocument document, Set<UUID> used) {
    int from = firstPage(range);
    int to = lastPage(range, document);
    List<SourceFragment> fragments =
        material.fragments(courseCohortId, document.id(), from, to).stream()
            .filter(fragment -> document.id().equals(fragment.documentId()))
            .filter(fragment -> fragment.pageNumber() >= from && fragment.pageNumber() <= to)
            .filter(fragment -> !used.contains(fragment.id()))
            .toList();
    return new DocumentCandidates(document.id(), fragments);
  }

  private static int firstPage(DocumentRange range) {
    return range.pageFrom() == null ? 1 : range.pageFrom();
  }

  private static int lastPage(DocumentRange range, MaterialDocument document) {
    return range.pageTo() == null ? document.pageCount() : range.pageTo();
  }
}
