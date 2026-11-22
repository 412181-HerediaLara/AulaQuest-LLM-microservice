package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.PackageQuery;
import ar.edu.utn.frc.tup.piv.llm.application.calibration.CalibrationResourceAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseRubricPackService;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.CalibrationPackageService;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.TeacherGlossary;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.lang.reflect.Method;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/** Descarga del paquete: cabeceras del ZIP, autorización previa a armar nada y permisos declarados. */
class CalibrationPackageControllerTest {

  private static final UUID COURSE = UUID.fromString("44444444-4444-4444-8444-444444444444");
  private static final UUID CHALLENGE = UUID.fromString("55555555-5555-4555-8555-555555555555");
  private static final UUID TEACHER = UUID.fromString("66666666-6666-4666-8666-666666666666");

  private final CalibrationResourceAuthorization authorization = mock(CalibrationResourceAuthorization.class);
  private final CourseRubricPackService packs = mock(CourseRubricPackService.class);
  private final CalibrationPackageController controller = new CalibrationPackageController(authorization,
      new CalibrationPackageService(packs, new ObjectMapper(), new TeacherGlossary(new ObjectMapper())));

  @BeforeEach
  void authenticate() {
    HumanPrincipalTestSupport.asHumanUser(TEACHER, "PROFESSOR");
    when(packs.list(COURSE)).thenReturn(List.of());
  }

  @AfterEach
  void clear() {
    HumanPrincipalTestSupport.clear();
  }

  @Test
  void theCoursePackageIsAZipAttachmentNamedAfterTheCourse() {
    ResponseEntity<byte[]> response = controller.courseCalibrationPackage(COURSE, new PackageQuery(null, null, null), "req-1", null);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(response.getHeaders().getContentType()).hasToString("application/zip");
    assertThat(response.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION))
        .startsWith("attachment")
        .contains("calibracion-curso-" + COURSE + ".zip");
    assertThat(response.getBody()).isNotEmpty();
    verify(authorization).requireCourseTeacher(eq(COURSE), any());
  }

  @Test
  void theChallengeQueryParameterSelectsTheChallengePackage() {
    var query = new PackageQuery(CHALLENGE, "Programación I", "Recursión");
    ResponseEntity<byte[]> response = controller.courseCalibrationPackage(COURSE, query, "req-2", null);

    assertThat(response.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION))
        .contains("calibracion-desafio-" + CHALLENGE + ".zip");
  }

  @Test
  void aTeacherWithoutAccessGetsNothingBuiltAndNoPackage() {
    doThrow(new IllegalStateException("sin acceso al curso"))
        .when(authorization).requireCourseTeacher(any(), any());

    assertThatThrownBy(() -> controller.courseCalibrationPackage(COURSE, new PackageQuery(null, null, null), "req-3", null))
        .isInstanceOf(IllegalStateException.class);
    verifyNoInteractions(packs);
  }

  @Test
  void thePlatformPackageIsAvailableToTheAdministratorAsAZip() {
    ResponseEntity<byte[]> response = controller.platformCalibrationPackage("req-4", null);

    assertThat(response.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION))
        .contains("calibracion-plataforma.zip");
  }

  @Test
  void theCoursePackageDeclaresTheSamePermissionAsReadingTheCourseCalibration() throws NoSuchMethodException {
    Method method = CalibrationPackageController.class.getMethod("courseCalibrationPackage",
        UUID.class, PackageQuery.class, String.class, String.class);
    RequirePermission permission = method.getAnnotation(RequirePermission.class);

    assertThat(permission.value()).isEqualTo("llm.calibrations.read");
    assertThat(permission.legacyRoles()).contains("ADMIN", "PROFESSOR", "TEACHER", "DOCENTE");
  }

  @Test
  void thePlatformPackageDeclaresTheAdministrationPermissionOnly() throws NoSuchMethodException {
    Method method = CalibrationPackageController.class.getMethod("platformCalibrationPackage",
        String.class, String.class);
    RequirePermission permission = method.getAnnotation(RequirePermission.class);

    assertThat(permission.value()).isEqualTo("llm.calibration-admin.read");
    assertThat(permission.legacyRoles()).containsExactly("ADMIN");
  }
}
