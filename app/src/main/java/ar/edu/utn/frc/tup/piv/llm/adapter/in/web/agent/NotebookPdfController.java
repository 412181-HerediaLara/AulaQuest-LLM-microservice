package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.STUDENT_ROLE;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookPdfService;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.PdfConfig;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Resumen en PDF del cuaderno (SDD 22, F14): el alumno lo pide desde el modal «Crear PDF» sobre
 * un resumen con plan, y lo descarga cuando está. Solo el alumno activo del curso y solo sus
 * resúmenes y sus PDF. */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}/agent/notebook")
public class NotebookPdfController {
  /** Permiso de lectura del chat del agente. */
  private static final String READ = "llm.conversation.read";
  /** Permiso de escritura del chat del agente. */
  private static final String WRITE = "llm.conversation.write";
  /** Etiquetas que se le pueden poner al PDF al crearlo. */
  private static final int MAX_LABELS = 20;

  /** Quién puede abrir el cuaderno y dónde. */
  private final NotebookAccess access;
  /** PDF de los resúmenes. */
  private final NotebookPdfService pdfs;

  /** @param accessParam quién puede abrir el cuaderno y dónde
   * @param pdfsParam PDF de los resúmenes */
  public NotebookPdfController(NotebookAccess accessParam, NotebookPdfService pdfsParam) {
    this.access = accessParam;
    this.pdfs = pdfsParam;
  }

  /** @param courseId cohorte
   * @param messageId resumen del que sale
   * @param idempotencyKey clave del pedido: repetirla devuelve el mismo PDF
   * @param request cómo es el documento
   * @return 202 con la fuente PDF en cola */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = WRITE, legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE})
  @PostMapping("/messages/{messageId}/summary-pdf")
  public ResponseEntity<NotebookController.SourceView> create(@PathVariable UUID courseId,
      @PathVariable UUID messageId, @RequestHeader(value = "Idempotency-Key", required = false) UUID idempotencyKey,
      @Valid @RequestBody PdfRequest request) {
    CallerIdentity student = access.requireHumanStudent(courseId);
    access.requireAvailable(courseId);
    var source = pdfs.request(courseId, student, messageId, request.toConfig(), idempotencyKey);
    return ResponseEntity.status(HttpStatus.ACCEPTED).body(NotebookController.SourceView.ofOwn(source));
  }

  /** @param courseId cohorte
   * @param sourceId fuente PDF
   * @return el archivo, para descargar */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = READ, legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE})
  @GetMapping("/sources/{sourceId}/file")
  public ResponseEntity<byte[]> download(@PathVariable UUID courseId, @PathVariable UUID sourceId) {
    CallerIdentity student = access.requireHumanStudent(courseId);
    access.requireAvailable(courseId);
    var file = pdfs.download(courseId, student, sourceId);
    return ResponseEntity.ok()
        .contentType(MediaType.APPLICATION_PDF)
        .contentLength(file.bytes().length)
        .cacheControl(CacheControl.noStore().cachePrivate())
        .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
            .filename(PdfConfig.fileNameOf(file.name()), java.nio.charset.StandardCharsets.UTF_8).build().toString())
        .header("X-Content-Type-Options", "nosniff")
        .body(file.bytes());
  }

  /** Cómo es el documento.
   * @param name nombre de la fuente y del archivo
   * @param pages hojas aproximadas
   * @param pageSize a4 o letter
   * @param fontSize normal o large
   * @param cover si lleva portada
   * @param toc si lleva índice
   * @param sourcesList si lleva las fuentes al final
   * @param labelIds etiquetas del alumno */
  public record PdfRequest(
      @NotNull @Size(min = PdfConfig.MIN_NAME_CHARS, max = PdfConfig.MAX_NAME_CHARS) String name,
      @NotNull @Min(1) Integer pages,
      @JsonProperty("page_size") String pageSize,
      @JsonProperty("font_size") String fontSize,
      Boolean cover,
      Boolean toc,
      @JsonProperty("sources_list") Boolean sourcesList,
      @JsonProperty("label_ids") @Size(max = MAX_LABELS) List<UUID> labelIds) {

    PdfConfig toConfig() {
      var size = pageSize == null ? PdfConfig.PageSize.A4
          : PdfConfig.PageSize.of(pageSize).orElseThrow(() -> outOfCatalog("page_size"));
      var font = fontSize == null ? PdfConfig.FontSize.NORMAL
          : PdfConfig.FontSize.of(fontSize).orElseThrow(() -> outOfCatalog("font_size"));
      try {
        return new PdfConfig(name, pages, size, font, !Boolean.FALSE.equals(cover), !Boolean.FALSE.equals(toc),
            !Boolean.FALSE.equals(sourcesList), labelIds);
      } catch (IllegalArgumentException invalid) {
        throw CatalogCodes.unprocessable("El nombre del documento no es válido", "name",
            CatalogCodes.VALIDATION_OUT_OF_RANGE, Map.of("min", PdfConfig.MIN_NAME_CHARS, "max",
                PdfConfig.MAX_NAME_CHARS));
      }
    }
  }

  private static RuntimeException outOfCatalog(String field) {
    return CatalogCodes.unprocessable("Opción fuera del catálogo", field, CatalogCodes.VALIDATION_OUT_OF_RANGE,
        Map.of());
  }
}
