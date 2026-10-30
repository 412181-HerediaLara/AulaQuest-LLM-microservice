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
 * del curso en el que se basa para responder. Es el material activo del RAG de la
 * cohorte; cuando el tutor filtre por unidad, la lista debería seguir ese mismo
 * filtro. No usa el modelo: es una consulta, sin costo ni plazo de IA. */
@Component
public class TutorWelcome {
  /** Materiales que se nombran; el resto se resume en una línea. */
  static final int MAX_LISTED = 10;

  /** Textos en español. */
  private static final Texts SPANISH = new Texts(
      "¡Hola! Te voy a ayudar con este desafío.",
      " Para responderte me baso en este material del curso:",
      " Este curso todavía no tiene material cargado, así que te voy a responder sin material de referencia.",
      "y %d más");
  /** Textos en inglés. */
  private static final Texts ENGLISH = new Texts(
      "Hi! I'm here to help you with this challenge.",
      " To answer you, I rely on this course material:",
      " This course has no material uploaded yet, so I'll answer without reference material.",
      "and %d more");
  /** Textos en portugués. */
  private static final Texts PORTUGUESE = new Texts(
      "Olá! Vou te ajudar com este desafio.",
      " Para te responder, eu me baseio neste material do curso:",
      " Este curso ainda não tem material carregado, então vou responder sem material de referência.",
      "e mais %d");

  /** Material activo del RAG de la cohorte. */
  private final RagActiveDocumentQueryPort documents;
  /** Modo de IA del curso, o {@code null}. */
  private final CourseAiGuard courseAi;

  /** @param greeting saludo
   * @param intro antes de la lista
   * @param noMaterial cuando el curso no tiene material
   * @param rest formato de los materiales que no se nombran */
  private record Texts(String greeting, String intro, String noMaterial, String rest) { }

  /** @param documentsParam material activo del RAG de la cohorte */
  public TutorWelcome(RagActiveDocumentQueryPort documentsParam) {
    this(documentsParam, Optional.empty());
  }

  /** @param documentsParam material activo del RAG de la cohorte
   * @param courseAiParam modo de IA de cada curso; sin él, siempre hay bienvenida */
  @Autowired
  public TutorWelcome(RagActiveDocumentQueryPort documentsParam, Optional<CourseAiGuard> courseAiParam) {
    this.documents = Objects.requireNonNull(documentsParam, "documents");
    this.courseAi = courseAiParam.orElse(null);
  }

  /** @param courseCohortId cohorte de la conversación
   * @param language idioma de la plataforma ("es", "en" o "pt"); otro valor, español
   * @return el texto del primer mensaje del tutor, o {@code null} si el curso
   *     tiene la IA apagada: el tutor no va a responder */
  public String message(UUID courseCohortId, String language) {
    if (courseAi != null && !courseAi.allows(courseCohortId)) {
      return null;
    }
    Texts texts = texts(language);
    List<String> names = materialNames(courseCohortId);
    var text = new StringBuilder(texts.greeting());
    if (names.isEmpty()) {
      return text.append(texts.noMaterial()).toString();
    }
    text.append(texts.intro());
    names.stream().limit(MAX_LISTED).forEach(name -> text.append("\n- ").append(name));
    int rest = names.size() - MAX_LISTED;
    if (rest > 0) {
      text.append("\n- ").append(String.format(Locale.ROOT, texts.rest(), rest));
    }
    return text.toString();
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
  private List<String> materialNames(UUID courseCohortId) {
    Set<String> names = new LinkedHashSet<>();
    for (RagDocument document : documents.findActiveByCourse(courseCohortId)) {
      String name = document.metadata() == null ? null : document.metadata().fileName();
      if (name != null && !name.isBlank()) {
        names.add(name.strip());
      }
    }
    return List.copyOf(names);
  }
}
