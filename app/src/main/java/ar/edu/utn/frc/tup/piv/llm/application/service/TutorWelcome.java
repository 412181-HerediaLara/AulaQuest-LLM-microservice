package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagActiveDocumentQueryPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Primer mensaje del tutor al abrir una conversación: saluda y lista el material
 * del curso disponible. Es el material activo del RAG de la
 * cohorte, acotado a la unidad del desafío y unidades anteriores cuando rige el
 * alcance por unidad (HU 11990). No usa el modelo: es una consulta, sin costo ni
 * plazo de IA. */
@Component
public class TutorWelcome {
  /** Materiales que se nombran; el resto se resume en una línea. */
  static final int MAX_LISTED = 10;

  /** Textos en español. */
  private static final Texts SPANISH = new Texts(
      "¡Hola! Te voy a ayudar con este desafío.",
      " Este es el material disponible en el curso:",
      " Este es el material disponible hasta esta unidad:",
      " Esta unidad todavía no tiene material propio. Este es el material disponible hasta ahora:",
      new EmptyTexts(" Este curso todavía no tiene material cargado, así que te voy a responder sin material de referencia.",
      " Para esta unidad todavía no tengo material de referencia, así que te voy a responder sin él."),
      "y %d más");
  /** Textos en inglés. */
  private static final Texts ENGLISH = new Texts(
      "Hi! I'm here to help you with this challenge.",
      " This is the material available in the course:",
      " This is the material available up to this unit:",
      " This unit has no material of its own yet. This is the material available so far:",
      new EmptyTexts(" This course has no material uploaded yet, so I'll answer without reference material.",
      " For this unit I don't have reference material yet, so I'll answer without it."),
      "and %d more");
  /** Textos en portugués. */
  private static final Texts PORTUGUESE = new Texts(
      "Olá! Vou te ajudar com este desafio.",
      " Este é o material disponível no curso:",
      " Este é o material disponível até esta unidade:",
      " Esta unidade ainda não tem material próprio. Este é o material disponível até agora:",
      new EmptyTexts(" Este curso ainda não tem material carregado, então vou responder sem material de referência.",
      " Para esta unidade ainda não tenho material de referência, então vou responder sem ele."),
      "e mais %d");

  /** Material activo del RAG de la cohorte. */
  private final RagActiveDocumentQueryPort documents;
  /** Modo de IA del curso, o {@code null}. */
  private final CourseAiGuard courseAi;
  /** Delimitación opcional de documentos por unidad. */
  private final TutorUnitScope unitScope;

  /** @param greeting saludo
   * @param intro curso
   * @param unitIntro unidad
   * @param earlierIntro anteriores
   * @param empty ausencia de material
   * @param rest restantes */
  private record Texts(
      String greeting, String intro, String unitIntro, String earlierIntro,
      EmptyTexts empty, String rest) { }

  /** @param noMaterial curso vacío
   * @param noUnitMaterial unidad vacía */
  private record EmptyTexts(String noMaterial, String noUnitMaterial) { }

  /** @param documentsParam material activo del RAG de la cohorte */
  public TutorWelcome(RagActiveDocumentQueryPort documentsParam) {
    this(documentsParam, Optional.empty(), Optional.empty());
  }

  /** @param documentsParam material activo del RAG de la cohorte
   * @param courseAiParam modo de IA de cada curso; sin él, siempre hay bienvenida */
  public TutorWelcome(
      RagActiveDocumentQueryPort documentsParam, Optional<CourseAiGuard> courseAiParam) {
    this(documentsParam, courseAiParam, Optional.empty());
  }

  /** @param documentsParam material activo del RAG de la cohorte
   * @param courseAiParam modo de IA de cada curso; sin él, siempre hay bienvenida
   * @param unitScopeParam alcance opcional de material por unidad */
  @Autowired
  public TutorWelcome(
      RagActiveDocumentQueryPort documentsParam,
      Optional<CourseAiGuard> courseAiParam,
      Optional<TutorUnitScope> unitScopeParam) {
    this.documents = Objects.requireNonNull(documentsParam, "documents");
    this.courseAi = Objects.requireNonNull(courseAiParam, "courseAi").orElse(null);
    this.unitScope = Objects.requireNonNull(unitScopeParam, "unitScope").orElse(null);
  }

  /** @param courseCohortId cohorte de la conversación
   * @param courseSectionId sección de Cursos del desafío, o {@code null}
   * @param language idioma de la plataforma ("es", "en" o "pt"); otro valor, español
   * @return el texto del primer mensaje del tutor, o {@code null} si el curso
   *     tiene la IA apagada: el tutor no va a responder */
  public String message(UUID courseCohortId, UUID courseSectionId, String language) {
    if (courseAi != null && !courseAi.allows(courseCohortId)) {
      return null;
    }
    Texts texts = texts(language);
    List<RagDocument> allDocs = documents.findActiveByCourse(courseCohortId);
    if (allDocs.isEmpty()) {
      return new StringBuilder(texts.greeting()).append(texts.empty().noMaterial()).toString();
    }
    Scope scope = resolveScope(courseCohortId, courseSectionId);
    List<RagDocument> effectiveDocs = scope.allowed().isPresent()
        ? allDocs.stream().filter(d -> scope.allowed().get().contains(d.id())).toList()
        : allDocs;
    List<String> names = extractNames(effectiveDocs);
    var text = new StringBuilder(texts.greeting());
    if (names.isEmpty()) {
      return text.append(scope.allowed().isPresent() ? texts.empty().noUnitMaterial() : texts.empty().noMaterial()).toString();
    }
    text.append(intro(texts, effectiveDocs, scope));
    names.stream().limit(MAX_LISTED).forEach(name -> text.append("\n- ").append(name));
    int rest = names.size() - MAX_LISTED;
    if (rest > 0) {
      text.append("\n- ").append(String.format(Locale.ROOT, texts.rest(), rest));
    }
    return text.toString();
  }

  /** @param allowed documentos permitidos
   * @param classification clasificación de los documentos */
  private record Scope(Optional<Set<UUID>> allowed,
      Optional<TutorUnitScope.Classification> classification) { }

  private Scope resolveScope(UUID courseCohortId, UUID courseSectionId) {
    Optional<Set<UUID>> allowed = unitScope != null && courseSectionId != null
        ? unitScope.documentsFor(courseCohortId, courseSectionId) : Optional.empty();
    Optional<TutorUnitScope.Classification> classification = allowed.isPresent()
        ? unitScope.classifyDocuments(courseCohortId, courseSectionId) : Optional.empty();
    return new Scope(allowed, classification);
  }

  private static String intro(Texts texts, List<RagDocument> effectiveDocs, Scope scope) {
    if (scope.classification().isEmpty()) {
      return texts.intro();
    }
    var classification = scope.classification().get();
    boolean hasOwn = effectiveDocs.stream().anyMatch(doc -> classification.own().contains(doc.id()));
    boolean hasEarlier = effectiveDocs.stream().anyMatch(doc -> classification.earlier().contains(doc.id()));
    if (hasOwn) {
      return texts.unitIntro();
    }
    return hasEarlier ? texts.earlierIntro() : texts.intro();
  }

  /** @param courseCohortId cohorte de la conversación
   * @param language idioma de la plataforma ("es", "en" o "pt"); otro valor, español
   * @return el texto del primer mensaje del tutor, o {@code null} si el curso
   *     tiene la IA apagada: el tutor no va a responder */
  public String message(UUID courseCohortId, String language) {
    return message(courseCohortId, null, language);
  }

  private static Texts texts(String language) {
    String code = language == null ? "" : language.toLowerCase(Locale.ROOT);
    return switch (code) {
      case "en" -> ENGLISH;
      case "pt" -> PORTUGUESE;
      default -> SPANISH;
    };
  }

  // Un mismo archivo puede tener varias versiones activas: se nombra una vez.
  private static List<String> extractNames(List<RagDocument> docs) {
    Set<String> names = new LinkedHashSet<>();
    for (RagDocument document : docs) {
      String name = document.metadata() == null ? null : document.metadata().fileName();
      if (name != null && !name.isBlank()) {
        names.add(name.strip());
      }
    }
    return List.copyOf(names);
  }
}
