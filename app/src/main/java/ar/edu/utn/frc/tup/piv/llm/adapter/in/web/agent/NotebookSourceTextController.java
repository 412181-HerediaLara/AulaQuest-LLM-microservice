package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.STUDENT_ROLE;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookSourceTextService;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** El alumno ve el texto leído de una fuente propia del cuaderno. No es el
 * original: ese lo sirve {@link NotebookSourceFileController}. Solo el dueño. */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}/agent/notebook/sources")
public class NotebookSourceTextController {
  /** Permiso para ver fuentes. */
  private static final String READ = "llm.conversation.read";

  /** Quién puede abrir el cuaderno y dónde. */
  private final NotebookAccess access;
  /** Texto leído de las fuentes propias. */
  private final NotebookSourceTextService texts;

  /** @param accessParam quién puede abrir el cuaderno y dónde
   * @param textsParam texto leído de las fuentes propias */
  public NotebookSourceTextController(NotebookAccess accessParam, NotebookSourceTextService textsParam) {
    this.access = accessParam;
    this.texts = textsParam;
  }

  /** @param courseId cohorte
   * @param sourceId fuente propia
   * @return la fuente con su texto por página */
  @RequirePermission(value = READ, legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE})
  @GetMapping("/{sourceId}/text")
  public TextView text(@PathVariable UUID courseId, @PathVariable UUID sourceId) {
    var student = access.requireHumanStudent(courseId);
    access.requireAvailable(courseId);
    var read = texts.read(courseId, student, sourceId);
    var source = read.source();
    return new TextView(source.id(), source.name(), source.kind().name().toLowerCase(Locale.ROOT),
        source.state().name().toLowerCase(Locale.ROOT),
        read.pages().stream().map(p -> new PageView(p.pageNumber(), p.text())).toList());
  }

  /** @param id fuente
   * @param name nombre visible
   * @param kind file, link, video o note
   * @param state queued, running, ready o failed
   * @param pages texto leído, por página; vacío si no está lista */
  public record TextView(UUID id, String name, String kind, String state, List<PageView> pages) { }

  /** @param pageNumber página de la fuente
   * @param text texto plano de la página */
  public record PageView(@JsonProperty("page_number") int pageNumber, String text) { }
}
