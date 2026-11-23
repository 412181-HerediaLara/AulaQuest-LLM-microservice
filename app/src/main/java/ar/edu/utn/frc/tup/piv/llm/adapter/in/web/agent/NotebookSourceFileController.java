package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.STUDENT_ROLE;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookSourceFileService;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** El alumno ve o descarga el archivo de una fuente propia: el original
 * tal cual lo subió o el PDF que generó el cuaderno (SDD 22). Un PDF
 * válido va incrustado y lo demás como descarga. Solo el dueño: ajena o
 * sin archivo responde 404, y un PDF que todavía se genera, 409. */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}/agent/notebook/sources")
public class NotebookSourceFileController {
  /** Permiso para ver fuentes. */
  private static final String READ = "llm.conversation.read";

  /** Quién puede abrir el cuaderno y dónde. */
  private final NotebookAccess access;
  /** Archivos de las fuentes propias: el original o el PDF generado. */
  private final NotebookSourceFileService originals;

  /** @param accessParam quién puede abrir el cuaderno y dónde
   * @param originalsParam archivos de las fuentes propias */
  public NotebookSourceFileController(NotebookAccess accessParam, NotebookSourceFileService originalsParam) {
    this.access = accessParam;
    this.originals = originalsParam;
  }

  /** @param courseId cohorte
   * @param sourceId fuente propia
   * @return el archivo original, sin caché compartida */
  @RequirePermission(value = READ, legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE})
  @GetMapping("/{sourceId}/file")
  public ResponseEntity<byte[]> file(@PathVariable UUID courseId, @PathVariable UUID sourceId) {
    var student = access.requireHumanStudent(courseId);
    access.requireAvailable(courseId);
    var file = originals.file(courseId, student, sourceId);
    var original = file.original();
    var disposition = (file.inline() ? ContentDisposition.inline() : ContentDisposition.attachment())
        .filename(original.name() == null ? "original" : original.name(), StandardCharsets.UTF_8).build();
    return ResponseEntity.ok()
        .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
        .header("X-Content-Type-Options", "nosniff")
        .cacheControl(CacheControl.noStore().cachePrivate())
        .contentType(file.inline() ? MediaType.APPLICATION_PDF : typeOf(original.mediaType()))
        .body(original.bytes());
  }

  // Un tipo guardado que no se puede leer se sirve como bytes sin interpretar.
  private static MediaType typeOf(String stored) {
    if (stored == null || stored.isBlank()) {
      return MediaType.APPLICATION_OCTET_STREAM;
    }
    try {
      return MediaType.parseMediaType(stored);
    } catch (InvalidMediaTypeException unreadable) {
      return MediaType.APPLICATION_OCTET_STREAM;
    }
  }
}
