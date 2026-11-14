package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.help;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GatewayUserSupport;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.HumanPrincipalSupport;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles;
import ar.edu.utn.frc.tup.piv.llm.application.service.help.HelpManualAdminService;
import ar.edu.utn.frc.tup.piv.llm.application.service.help.HelpManualIngestionService;
import ar.edu.utn.frc.tup.piv.llm.application.service.help.HelpManualTarget;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManual;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpInvalidParameterException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPdfValidationException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpScope;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpSourceFormat;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** Controlador de manuales de ayuda. */
@RestController
@RequestMapping("${app.api.private-path}/v1/help/manuals")
public class HelpManualController {

  /** Tipo de contenido del manual Markdown. */
  private static final MediaType MARKDOWN_UTF8 = MediaType.parseMediaType("text/markdown; charset=utf-8");

  /** Servicio de carga e indexación de manuales. */
  private final HelpManualIngestionService ingestionService;

  /** Servicio de consulta y retiro de manuales. */
  private final HelpManualAdminService adminService;

  /** Constructor.
   * @param ingestionServiceParam servicio de carga
   * @param adminServiceParam servicio de consulta
   */
  public HelpManualController(
      HelpManualIngestionService ingestionServiceParam,
      HelpManualAdminService adminServiceParam) {
    this.ingestionService = ingestionServiceParam;
    this.adminService = adminServiceParam;
  }

  /** Recibe un manual y lo indexa en segundo plano.
   * @param file archivo PDF o paquete ZIP de manual Markdown
   * @param audienceParam audiencia
   * @param request petición HTTP
   * @return manual en INDEXING (202); consultar el listado hasta ACTIVE o FAILED
   */
  @RequirePermission(
      value = "llm.help-manual.write",
      legacyRoles = {LegacyRoles.PLATFORM_SUPER_ADMIN_ROLE})
  @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
  public ResponseEntity<HelpManualResponse> uploadManual(
      @RequestParam("file") MultipartFile file,
      @RequestParam("audience") String audienceParam,
      HttpServletRequest request) {

    GatewayUserSupport.requireHumanAccount();
    if (file == null || file.isEmpty()) {
      throw new HelpPdfValidationException("Debe proporcionar un archivo PDF");
    }

    HelpAudience audience = parseAudience(audienceParam);
    UUID uploadedBy = HumanPrincipalSupport.requireUser().delegatedUserId();
    String fileName = file.getOriginalFilename() != null ? file.getOriginalFilename() : "manual.pdf";

    byte[] bytes;
    try {
      bytes = file.getBytes();
    } catch (IOException e) {
      HelpPdfValidationException ex = new HelpPdfValidationException("Error al leer el contenido del archivo");
      ex.initCause(e);
      throw ex;
    }

    HelpManual accepted = ingestionService.submit(
        bytes, fileName, new HelpManualTarget(audience, HelpScope.PLATFORM, null), uploadedBy);

    return ResponseEntity.status(HttpStatus.ACCEPTED)
        .body(HelpManualResponse.fromDomain(accepted));
  }

  /** Lista manuales con filtros opcionales.
   * @param audienceParam audiencia opcional
   * @param statusParam estado opcional
   * @return lista de manuales
   */
  @RequirePermission(
      value = "llm.help-manual.read",
      legacyRoles = {LegacyRoles.PLATFORM_SUPER_ADMIN_ROLE})
  @GetMapping
  public ResponseEntity<List<HelpManualResponse>> listManuals(
      @RequestParam(value = "audience", required = false) String audienceParam,
      @RequestParam(value = "status", required = false) String statusParam) {

    GatewayUserSupport.requireHumanAccount();
    HelpAudience audience = audienceParam != null && !audienceParam.isBlank()
        ? parseAudience(audienceParam) : null;
    HelpManualStatus status = statusParam != null && !statusParam.isBlank()
        ? parseStatus(statusParam) : null;

    List<HelpManual> manuals = adminService.list(audience, status, null);
    List<HelpManualResponse> response = manuals.stream()
        .map(HelpManualResponse::fromDomain).toList();

    return ResponseEntity.ok(response);
  }

  /** Devuelve el archivo original para verlo o bajarlo: el PDF, o el manual.md de un manual Markdown.
   * @param id identificador
   * @return bytes del archivo con Content-Disposition inline
   */
  @RequirePermission(
      value = "llm.help-manual.read",
      legacyRoles = {LegacyRoles.PLATFORM_SUPER_ADMIN_ROLE})
  @GetMapping(value = "/{id}/file")
  public ResponseEntity<byte[]> previewManual(@PathVariable UUID id) {
    GatewayUserSupport.requireHumanAccount();
    HelpManual manual = adminService.getForPreview(id);
    boolean markdown = manual.sourceFormat() == HelpSourceFormat.MARKDOWN;
    ContentDisposition disposition = ContentDisposition.inline()
        .filename(markdown ? markdownName(manual.fileName()) : manual.fileName(),
            java.nio.charset.StandardCharsets.UTF_8)
        .build();
    return ResponseEntity.ok()
        .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
        .header("X-Content-Type-Options", "nosniff")
        .contentType(markdown ? MARKDOWN_UTF8 : MediaType.APPLICATION_PDF)
        .body(manual.pdfBytes());
  }

  // El nombre subido (.zip) con la extensión cambiada a .md.
  private static String markdownName(String fileName) {
    int dot = fileName.lastIndexOf('.');
    return (dot > 0 ? fileName.substring(0, dot) : fileName) + ".md";
  }

  /** Borra un manual fallido; el activo no se puede retirar (409).
   * @param id identificador
   * @return 204 No Content
   */
  @RequirePermission(
      value = "llm.help-manual.write",
      legacyRoles = {LegacyRoles.PLATFORM_SUPER_ADMIN_ROLE})
  @DeleteMapping("/{id}")
  public ResponseEntity<Void> retireManual(@PathVariable UUID id) {
    GatewayUserSupport.requireHumanAccount();
    adminService.remove(id);
    return ResponseEntity.noContent().build();
  }

  // Un valor desconocido es un 400 del llamador, no un error interno.
  private static HelpAudience parseAudience(String value) {
    try {
      return HelpAudience.fromName(value);
    } catch (IllegalArgumentException e) {
      throw new HelpInvalidParameterException("audience no reconocida: " + value, e);
    }
  }

  private static HelpManualStatus parseStatus(String value) {
    try {
      return HelpManualStatus.fromName(value);
    } catch (IllegalArgumentException e) {
      throw new HelpInvalidParameterException("status no reconocido: " + value, e);
    }
  }
}
