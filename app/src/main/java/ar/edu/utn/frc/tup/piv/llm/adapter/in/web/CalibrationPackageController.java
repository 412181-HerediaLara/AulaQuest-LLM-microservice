package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.PackageQuery;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.HumanPrincipalSupport;
import ar.edu.utn.frc.tup.piv.llm.application.calibration.CalibrationResourceAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.CalibrationPackageService;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.CalibrationPackageService.CalibrationPackage;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.CalibrationPackageService.Names;
import java.util.UUID;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** Descarga del paquete con el que el docente arma la calibración con su
 * propio agente de IA. Mismos permisos que leer la calibración del curso;
 * la versión de plataforma exige administración. */
@RestController
public class CalibrationPackageController {

  /** Permiso de lectura de calibración del curso. */
  private static final String AUTHZ_PERMISSION_LLM_CALIBRATION_READ = "llm.calibrations.read";
  /** Permiso de lectura administrativa de calibración. */
  private static final String AUTHZ_PERMISSION_ADMIN_READ = "llm.calibration-admin.read";
  /** Encabezado de correlación HTTP. */
  private static final String REQUEST_ID_HEADER = "X-Request-Id";
  /** Encabezado de contexto W3C. */
  private static final String TRACEPARENT_HEADER = "traceparent";
  /** Tipo de contenido del paquete. */
  private static final String ZIP_MEDIA_TYPE = "application/zip";

  /** Autorización de recursos de calibración por curso. */
  private final CalibrationResourceAuthorization authorization;
  /** Armado del paquete descargable. */
  private final CalibrationPackageService packages;

  /**
   * @param authorizationParam autorización por curso
   * @param packagesParam armado del paquete
   */
  public CalibrationPackageController(CalibrationResourceAuthorization authorizationParam,
      CalibrationPackageService packagesParam) {
    this.authorization = authorizationParam;
    this.packages = packagesParam;
  }

  /**
   * Paquete del curso, o del desafío si se indica {@code challenge_id}.
   * @param courseId curso
   * @param query desafío, nombre del curso y título del desafío (opcionales)
   * @param requestId correlación de la petición
   * @param traceparent contexto W3C
   * @return ZIP descargable
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_CALIBRATION_READ,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @GetMapping("${app.api.private-path}/courses/{courseId}/calibration-package")
  public ResponseEntity<byte[]> courseCalibrationPackage(
      @PathVariable UUID courseId,
      @ModelAttribute PackageQuery query,
      @RequestHeader(REQUEST_ID_HEADER) String requestId,
      @RequestHeader(value = TRACEPARENT_HEADER, required = false) String traceparent) {
    authorization.requireCourseTeacher(courseId, HumanPrincipalSupport.requireUser());
    return zip(packages.build(courseId, query.challengeId(), new Names(query.courseName(), query.challengeTitle())));
  }

  /**
   * Paquete genérico de plataforma, sin curso (kind COURSE).
   *
   * @param requestId correlación de la petición
   * @param traceparent contexto W3C
   * @return ZIP descargable
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = AUTHZ_PERMISSION_ADMIN_READ, legacyRoles = {ADMIN_ROLE})
  @GetMapping("${app.api.private-path}/admin/calibration-package")
  public ResponseEntity<byte[]> platformCalibrationPackage(
      @RequestHeader(REQUEST_ID_HEADER) String requestId,
      @RequestHeader(value = TRACEPARENT_HEADER, required = false) String traceparent) {
    HumanPrincipalSupport.requireUser();
    return zip(packages.build(null, null));
  }

  private static ResponseEntity<byte[]> zip(CalibrationPackage pack) {
    return ResponseEntity.ok()
        .contentType(MediaType.parseMediaType(ZIP_MEDIA_TYPE))
        .header(HttpHeaders.CONTENT_DISPOSITION,
            ContentDisposition.attachment().filename(pack.fileName()).build().toString())
        .body(pack.zip());
  }
}
