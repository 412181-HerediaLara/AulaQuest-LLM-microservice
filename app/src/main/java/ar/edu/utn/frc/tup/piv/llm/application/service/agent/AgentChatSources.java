package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagActiveDocumentQueryPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.StudentSections;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/** Fuentes que el alumno elige para el chat del agente, como en un cuaderno:
 * los documentos con nombre de su material disponible
 * ({@link StudentMaterialScope}). Cada pregunta busca solo en las elegidas; un
 * pedido sin elección busca en todas, como antes. */
@Service
public class AgentChatSources {
  /** Material disponible del alumno. */
  private final StudentMaterialScope materials;
  /** Documentos activos del curso, con su nombre. */
  private final RagActiveDocumentQueryPort documents;

  /** @param materialsParam material disponible del alumno
   * @param documentsParam documentos activos del curso */
  public AgentChatSources(StudentMaterialScope materialsParam, RagActiveDocumentQueryPort documentsParam) {
    this.materials = materialsParam;
    this.documents = documentsParam;
  }

  /** @param id documento, el que acepta {@code document_ids}
   * @param name nombre visible
   * @param unit título de su unidad, o {@code null}
   * @param kind qué es: {@code file}, {@code link}, {@code video} u {@code other}
   * @param contentId identidad del material en Cursos, o {@code null} */
  public record Source(UUID id, String name, String unit, String kind, String contentId) {
    /** Una fuente de tipo desconocido ({@code other}) y sin material de Cursos.
     * @param idParam documento, el que acepta {@code document_ids}
     * @param nameParam nombre visible
     * @param unitParam título de su unidad, o {@code null} */
    public Source(UUID idParam, String nameParam, String unitParam) {
      this(idParam, nameParam, unitParam, "other", null);
    }

    /** Una fuente sin material de Cursos.
     * @param idParam documento, el que acepta {@code document_ids}
     * @param nameParam nombre visible
     * @param unitParam título de su unidad, o {@code null}
     * @param kindParam qué es: file, link, video u other */
    public Source(UUID idParam, String nameParam, String unitParam, String kindParam) {
      this(idParam, nameParam, unitParam, kindParam, null);
    }
  }

  /** @param scope material disponible del alumno
   * @param documents documentos en los que busca la pregunta
   * @param chosen nombres de las fuentes elegidas; vacío si no eligió */
  public record Selection(StudentMaterialScope.Scope scope, Set<UUID> documents, List<String> chosen) {
    /** Copia defensiva. */
    public Selection {
      documents = Set.copyOf(documents);
      chosen = List.copyOf(chosen);
    }
  }

  /** @param courseCohortId cohorte
   * @param student alumno
   * @return el material que el alumno tiene disponible para ver */
  public StudentMaterialScope.Scope scope(UUID courseCohortId, CallerIdentity student) {
    return materials.of(courseCohortId, student.delegatedUserId(), student);
  }

  /** @param courseCohortId cohorte
   * @param student alumno
   * @return las fuentes que puede elegir, por unidad y por nombre */
  public List<Source> list(UUID courseCohortId, CallerIdentity student) {
    return sources(courseCohortId, scope(courseCohortId, student));
  }

  /** @param courseCohortId cohorte
   * @param student alumno
   * @param requested fuentes elegidas, o {@code null} para todas
   * @return dónde busca la pregunta
   * @throws CodedException {@code LLM_AGENT_CHAT_NO_SOURCES} si no eligió
   *     ninguna fuente que todavía tenga disponible */
  public Selection select(UUID courseCohortId, CallerIdentity student, List<UUID> requested) {
    StudentMaterialScope.Scope scope = scope(courseCohortId, student);
    if (requested == null) {
      return new Selection(scope, scope.documents(), List.of());
    }
    Set<UUID> wanted = Set.copyOf(requested);
    List<Source> chosen = sources(courseCohortId, scope).stream()
        .filter(source -> wanted.contains(source.id())).toList();
    if (chosen.isEmpty()) {
      throw new CodedException(CatalogCodes.LLM_AGENT_CHAT_NO_SOURCES,
          "Elegí al menos una fuente del material para preguntarle al agente");
    }
    return new Selection(scope, chosen.stream().map(Source::id).collect(Collectors.toSet()),
        chosen.stream().map(Source::name).toList());
  }

  private List<Source> sources(UUID courseCohortId, StudentMaterialScope.Scope scope) {
    if (scope.documents().isEmpty()) {
      return List.of();
    }
    List<String> units = scope.units().available().stream().map(StudentSections.Unit::title).toList();
    return documents.findActiveByCourse(courseCohortId).stream()
        .filter(document -> scope.documents().contains(document.id()) && named(document))
        .map(document -> new Source(document.id(), document.fileName().strip(),
            scope.unitOfDocument().get(document.id()), kindOf(document), blankToNull(document.contentId())))
        .sorted(Comparator.comparingInt((Source source) -> position(units, source.unit()))
            .thenComparing(Source::name, String.CASE_INSENSITIVE_ORDER))
        .toList();
  }

  // Una subida manual anterior a EP-09 no tiene material en Cursos.
  private static String blankToNull(String value) {
    return value == null || value.isBlank() ? null : value.strip();
  }

  private static String kindOf(RagDocument document) {
    String type = document.sourceType();
    return type == null ? "other" : switch (type) {
      case "FILE" -> "file";
      case "LINK" -> "link";
      case "VIDEO" -> "video";
      default -> "other";
    };
  }

  private static boolean named(RagDocument document) {
    return document.metadata() != null && document.fileName() != null && !document.fileName().isBlank();
  }

  // Las fuentes sin unidad van al final.
  private static int position(List<String> units, String unit) {
    int index = unit == null ? -1 : units.indexOf(unit);
    return index < 0 ? units.size() : index;
  }
}
