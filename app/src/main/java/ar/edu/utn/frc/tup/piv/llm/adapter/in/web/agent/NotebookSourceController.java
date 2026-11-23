package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.STUDENT_ROLE;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookSourceService;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSource;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.util.List;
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
  /** Etiquetas del cuaderno. */
  private final ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookLabelService labels;

  /** PDF de los resúmenes (SDD 22), o {@code null} si no están desplegados. */
  private ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookPdfService pdfs;

  /** @param accessParam quién puede abrir el cuaderno y dónde
   * @param sourcesParam fuentes propias
   * @param labelsParam etiquetas del cuaderno */
  public NotebookSourceController(NotebookAccess accessParam, NotebookSourceService sourcesParam,
      ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookLabelService labelsParam) {
    this.access = accessParam;
    this.sources = sourcesParam;
    this.labels = labelsParam;
  }

  /** Reintenta en su cola un PDF que falló al generarse.
   * @param pdfsParam PDF de los resúmenes */
  @org.springframework.beans.factory.annotation.Autowired(required = false)
  public void usePdfs(ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookPdfService pdfsParam) {
    this.pdfs = pdfsParam;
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
    var student = access.requireHumanStudent(courseId);
    access.requireAvailable(courseId);
    var source = sources.addFile(courseId, student, file.getOriginalFilename(), file.getBytes());
    return ResponseEntity.status(HttpStatus.ACCEPTED).body(view(courseId, student, source, List.of()));
  }

  /** @param courseId cohorte
   * @param request dirección de una página o de un video de YouTube
   * @return 202 con la fuente en cola */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = WRITE, legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE})
  @PostMapping("/links")
  public ResponseEntity<NotebookController.SourceView> addLink(@PathVariable UUID courseId,
      @Valid @RequestBody LinkRequest request) {
    var student = access.requireHumanStudent(courseId);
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
    var student = access.requireHumanStudent(courseId);
    access.requireAvailable(courseId);
    var source = sources.get(courseId, student, sourceId);
    var labelNames = labels.labelNamesBySources(courseId, student, List.of(sourceId))
        .getOrDefault(sourceId, List.of());
    return view(courseId, student, source, labelNames);
  }

  /** @param courseId cohorte
   * @param sourceId fuente
   * @param request nuevo nombre y etiquetas
   * @return la fuente actualizada */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = WRITE, legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE})
  @PatchMapping("/{sourceId}")
  public NotebookController.SourceView rename(@PathVariable UUID courseId, @PathVariable UUID sourceId,
      @Valid @RequestBody UpdateSourceRequest request) {
    var student = access.requireHumanStudent(courseId);
    access.requireAvailable(courseId);
    var source = sources.get(courseId, student, sourceId);
    if (request.name() != null && !request.name().isBlank()) {
      source = sources.rename(courseId, student, sourceId, request.name());
    }
    if (request.labelIds() != null) {
      labels.assign(courseId, student, sourceId, request.labelIds());
    }
    var labelNames = labels.labelNamesBySources(courseId, student, List.of(sourceId))
        .getOrDefault(sourceId, List.of());
    return view(courseId, student, source, labelNames);
  }

  /** @param courseId cohorte
   * @param sourceId fuente fallida por algo que puede pasar
   * @return 202 con la fuente de nuevo en cola */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = WRITE, legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE})
  @PostMapping("/{sourceId}/retry")
  public ResponseEntity<NotebookController.SourceView> retry(@PathVariable UUID courseId,
      @PathVariable UUID sourceId) {
    var student = access.requireHumanStudent(courseId);
    access.requireAvailable(courseId);
    // Un PDF que falló al generarse vuelve a su cola de PDF (SDD 22); lo demás,
    // a la de lectura.
    var source = pdfs != null && pdfs.retryGeneration(courseId, student, sourceId)
        ? sources.get(courseId, student, sourceId) : sources.retry(courseId, student, sourceId);
    return ResponseEntity.status(HttpStatus.ACCEPTED).body(view(courseId, student, source, List.of()));
  }

  /** @param courseId cohorte
   * @param sourceId fuente, que se borra con todo lo leído de ella
   * @return 204 */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = WRITE, legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE})
  @DeleteMapping("/{sourceId}")
  public ResponseEntity<Void> delete(@PathVariable UUID courseId, @PathVariable UUID sourceId) {
    var student = access.requireHumanStudent(courseId);
    access.requireAvailable(courseId);
    sources.delete(courseId, student, sourceId);
    return ResponseEntity.noContent().build();
  }

  // La fuente con si tiene el original guardado: un duplicado puede ser viejo.
  private NotebookController.SourceView view(UUID courseId, CallerIdentity student, NotebookSource source,
      List<String> labelNames) {
    boolean original = sources.withOriginal(courseId, student, List.of(source.id())).contains(source.id());
    return NotebookController.SourceView.ofOwn(source, labelNames, original);
  }

  /** @param url dirección pública de una página o de un video de YouTube */
  public record LinkRequest(@NotBlank @Size(max = MAX_URL_CHARS) String url) { }

  /** @param name nombre nuevo de la fuente */
  public record RenameRequest(@NotBlank @Size(max = MAX_NAME_CHARS) String name) { }

  /** @param name nuevo nombre opcional
   * @param labelIds etiquetas a asignar, o null si no se modifican */
  public record UpdateSourceRequest(
      @Size(max = MAX_NAME_CHARS) String name,
      @com.fasterxml.jackson.annotation.JsonProperty("label_ids") List<UUID> labelIds) {
    /** Constructor de compatibilidad para solo renombre.
     * @param nameParam nuevo nombre */
    public UpdateSourceRequest(String nameParam) {
      this(nameParam, null);
    }
  }
}
