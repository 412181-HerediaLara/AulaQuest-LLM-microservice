package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.STUDENT_ROLE;

import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookSourceService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** Fuentes propias del cuaderno: el alumno suma archivos, links y videos, y
 * los renombra, reintenta o borra. Son privadas de él y sumarlas no gasta
 * créditos ni preguntas. Se leen aparte: la respuesta es 202 con la fuente en
 * cola, y su estado se consulta en el listado. */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}/agent/notebook/sources")
public class NotebookSourceController {
  /** Permiso para sumar, cambiar y borrar fuentes. */
  private static final String WRITE = "llm.conversation.write";
  /** Permiso para ver fuentes. */
  private static final String READ = "llm.conversation.read";
  /** Largo máximo de la dirección de un link. */
  private static final int MAX_URL_CHARS = 2048;
  /** Largo máximo del nombre de una fuente. */
  private static final int MAX_NAME_CHARS = 255;

  /** Quién puede abrir el cuaderno y dónde. */
  private final NotebookAccess access;
  /** Fuentes propias. */
  private final NotebookSourceService sources;

  /** @param accessParam quién puede abrir el cuaderno y dónde
   * @param sourcesParam fuentes propias */
  public NotebookSourceController(NotebookAccess accessParam, NotebookSourceService sourcesParam) {
    this.access = accessParam;
    this.sources = sourcesParam;
  }

  /** @param courseId cohorte
   * @param file archivo a sumar
   * @return 202 con la fuente en cola
   * @throws IOException si no se puede leer el archivo */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = WRITE, legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE})
  @PostMapping("/files")
  public ResponseEntity<NotebookController.SourceView> addFile(@PathVariable UUID courseId,
      @RequestParam("file") MultipartFile file) throws IOException {
    var student = access.student(courseId);
    access.requireAvailable(courseId);
    var source = sources.addFile(courseId, student, file.getOriginalFilename(), file.getBytes());
    return ResponseEntity.status(HttpStatus.ACCEPTED).body(NotebookController.SourceView.ofOwn(source));
  }

  /** @param courseId cohorte
   * @param request dirección de una página o de un video de YouTube
   * @return 202 con la fuente en cola */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = WRITE, legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE})
  @PostMapping("/links")
  public ResponseEntity<NotebookController.SourceView> addLink(@PathVariable UUID courseId,
      @Valid @RequestBody LinkRequest request) {
    var student = access.student(courseId);
    access.requireAvailable(courseId);
    var source = sources.addLink(courseId, student, request.url());
    return ResponseEntity.status(HttpStatus.ACCEPTED).body(NotebookController.SourceView.ofOwn(source));
  }

  /** @param courseId cohorte
   * @param sourceId fuente
   * @return la fuente propia, con su estado */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = READ, legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE})
  @GetMapping("/{sourceId}")
  public NotebookController.SourceView get(@PathVariable UUID courseId, @PathVariable UUID sourceId) {
    var student = access.student(courseId);
    access.requireAvailable(courseId);
    return NotebookController.SourceView.ofOwn(sources.get(courseId, student, sourceId));
  }

  /** @param courseId cohorte
   * @param sourceId fuente
   * @param request nuevo nombre
   * @return la fuente renombrada */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = WRITE, legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE})
  @PatchMapping("/{sourceId}")
  public NotebookController.SourceView rename(@PathVariable UUID courseId, @PathVariable UUID sourceId,
      @Valid @RequestBody RenameRequest request) {
    var student = access.student(courseId);
    access.requireAvailable(courseId);
    return NotebookController.SourceView.ofOwn(sources.rename(courseId, student, sourceId, request.name()));
  }

  /** @param courseId cohorte
   * @param sourceId fuente fallida por algo que puede pasar
   * @return 202 con la fuente de nuevo en cola */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = WRITE, legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE})
  @PostMapping("/{sourceId}/retry")
  public ResponseEntity<NotebookController.SourceView> retry(@PathVariable UUID courseId,
      @PathVariable UUID sourceId) {
    var student = access.student(courseId);
    access.requireAvailable(courseId);
    var source = sources.retry(courseId, student, sourceId);
    return ResponseEntity.status(HttpStatus.ACCEPTED).body(NotebookController.SourceView.ofOwn(source));
  }

  /** @param courseId cohorte
   * @param sourceId fuente, que se borra con todo lo leído de ella
   * @return 204 */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = WRITE, legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE})
  @DeleteMapping("/{sourceId}")
  public ResponseEntity<Void> delete(@PathVariable UUID courseId, @PathVariable UUID sourceId) {
    var student = access.student(courseId);
    access.requireAvailable(courseId);
    sources.delete(courseId, student, sourceId);
    return ResponseEntity.noContent().build();
  }

  /** @param url dirección pública de una página o de un video de YouTube */
  public record LinkRequest(@NotBlank @Size(max = MAX_URL_CHARS) String url) { }

  /** @param name nombre nuevo de la fuente */
  public record RenameRequest(@NotBlank @Size(max = MAX_NAME_CHARS) String name) { }
}
