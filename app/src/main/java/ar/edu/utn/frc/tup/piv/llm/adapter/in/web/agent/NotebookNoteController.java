package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.STUDENT_ROLE;

import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookLabelService;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookNoteService;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookNote;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Notas propias del cuaderno: el alumno las escribe en un editor, las vuelve
 * a abrir y las corrige. Son fuentes propias, privadas de él: se renombran,
 * etiquetan y borran por las rutas de las demás fuentes. Se leen aparte: la
 * respuesta es 202 con la fuente en cola. */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}/agent/notebook/sources/notes")
public class NotebookNoteController {
  /** Permiso para escribir y editar notas. */
  private static final String WRITE = "llm.conversation.write";
  /** Permiso para abrir una nota. */
  private static final String READ = "llm.conversation.read";
  /** Largo máximo del título de una nota. */
  private static final int MAX_TITLE_CHARS = 255;

  /** Quién puede abrir el cuaderno y dónde. */
  private final NotebookAccess access;
  /** Notas propias. */
  private final NotebookNoteService notes;
  /** Etiquetas del cuaderno. */
  private final NotebookLabelService labels;

  /** @param accessParam quién puede abrir el cuaderno y dónde
   * @param notesParam notas propias
   * @param labelsParam etiquetas del cuaderno */
  public NotebookNoteController(NotebookAccess accessParam, NotebookNoteService notesParam,
      NotebookLabelService labelsParam) {
    this.access = accessParam;
    this.notes = notesParam;
    this.labels = labelsParam;
  }

  /** @param courseId cohorte
   * @param request título, texto y formato
   * @return 202 con la fuente en cola */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = WRITE, legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE})
  @PostMapping
  public ResponseEntity<NotebookController.SourceView> create(@PathVariable UUID courseId,
      @Valid @RequestBody NoteRequest request) {
    var student = access.requireHumanStudent(courseId);
    access.requireAvailable(courseId);
    var source = notes.create(courseId, student, request.draft());
    return ResponseEntity.status(HttpStatus.ACCEPTED).body(NotebookController.SourceView.ofOwn(source));
  }

  /** @param courseId cohorte
   * @param sourceId nota
   * @return la nota con su texto, para abrirla en el editor */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = READ, legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE})
  @GetMapping("/{sourceId}")
  public NoteView get(@PathVariable UUID courseId, @PathVariable UUID sourceId) {
    var student = access.requireHumanStudent(courseId);
    access.requireAvailable(courseId);
    var note = notes.get(courseId, student, sourceId);
    var names = labels.labelNamesBySources(courseId, student, List.of(sourceId)).getOrDefault(sourceId, List.of());
    return NoteView.of(note, names);
  }

  /** @param courseId cohorte
   * @param sourceId nota
   * @param request título, texto y formato nuevos
   * @return 202 con la fuente de nuevo en cola, o 200 si solo cambió el título */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = WRITE, legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE})
  @PutMapping("/{sourceId}")
  public ResponseEntity<NotebookController.SourceView> update(@PathVariable UUID courseId,
      @PathVariable UUID sourceId, @Valid @RequestBody NoteRequest request) {
    var student = access.requireHumanStudent(courseId);
    access.requireAvailable(courseId);
    var edited = notes.update(courseId, student, sourceId, request.draft());
    var names = labels.labelNamesBySources(courseId, student, List.of(sourceId)).getOrDefault(sourceId, List.of());
    var view = NotebookController.SourceView.ofOwn(edited.source(), names);
    return ResponseEntity.status(edited.reindexed() ? HttpStatus.ACCEPTED : HttpStatus.OK).body(view);
  }

  /** @param title título de la nota
   * @param content texto de la nota; su largo máximo lo fija el límite del cuaderno
   * @param format {@code txt}, {@code md} o {@code html} */
  public record NoteRequest(
      @NotBlank @Size(max = MAX_TITLE_CHARS) String title,
      @NotBlank String content,
      @NotBlank String format) {
    /** @return la nota como la recibe el servicio */
    NotebookNoteService.NoteDraft draft() {
      return new NotebookNoteService.NoteDraft(title, content, format);
    }
  }

  // Nota tal como se ve en el editor. `//` y no Javadoc: PMD CommentSize topa
  // el Javadoc en 6 líneas.
  // - id: nota; title: título; content: texto tal como se escribió.
  // - format: txt, md o html; state: queued, running, ready o failed.
  // - labels: etiquetas asignadas; failure: por qué falló, o null.
  public record NoteView(UUID id, String title, String content, String format, String state, List<String> labels,
      NotebookController.FailureView failure) {
    /** @param note nota propia
     * @param labelNames etiquetas asignadas
     * @return cómo se ve al abrirla en el editor */
    static NoteView of(NotebookNote note, List<String> labelNames) {
      var source = note.source();
      var failure = source.failure();
      return new NoteView(source.id(), source.name(), note.content(), note.format().wire(),
          source.state().name().toLowerCase(java.util.Locale.ROOT), labelNames,
          failure == null ? null : new NotebookController.FailureView(failure.message(), failure.retryable()));
    }
  }
}
