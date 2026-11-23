package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookCourseSettingsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookInstitutionPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookInstitutionSettingsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookPdfSettingsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookPdfSettingsPort.Course;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookPdfSettingsPort.Platform;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookCourseSettingsService.CourseKey;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.PdfConfig;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Límites del resumen en PDF (SDD 22, D13, D14 y Q11). El ADMIN fija si se
 * puede y cuántas hojas para la organización. El docente los limita en su curso
 * con cualquier key: con la de la institución solo puede restringir (apagarlo,
 * bajar las hojas o bajar el tope de archivos), porque el consumo lo paga la
 * organización; con la suya fija las hojas que quiera, pero nunca prende lo que
 * el ADMIN apagó. Con la política del curso cortada no se cambia nada. */
@Service
public class NotebookPdfSettingsService {
  /** Campo del interruptor en el pedido. */
  static final String PDF_ENABLED = "pdf_enabled";
  /** Campo de las hojas en el pedido. */
  static final String PDF_MAX_PAGES = "pdf_max_pages";
  /** Campo del tope de archivos en el pedido. */
  static final String MAX_FILES = "max_files";
  /** Campo que dice con qué key responde el curso. */
  static final String ANSWERS_WITH = "answers_with";

  /** Límites guardados. */
  private final NotebookPdfSettingsPort settings;
  /** Con qué key responde el curso y los topes que rigen. */
  private final NotebookCourseSettingsService courses;
  /** Lock del curso, el mismo de la configuración del cuaderno. */
  private final NotebookCourseSettingsPort courseLocks;
  /** Lo que fija la institución para el curso. */
  private final NotebookInstitutionPolicyPort institutions;
  /** Configuración guardada de la organización. */
  private final NotebookInstitutionSettingsPort institutionRows;
  /** Lo que rige en una organización sin configuración guardada. */
  private final NotebookInstitutionDefaults institutionDefaults;
  /** Lo de una organización que todavía no guardó su configuración: el PDF apagado. */
  private final Platform fallback;
  /** Bandera del servicio y guarda técnica de hojas. */
  private final NotebookPdfProperties properties;

  /** @param settingsParam límites guardados
   * @param coursesParam con qué key responde el curso y los topes que rigen
   * @param courseLocksParam lock del curso
   * @param institutionsParam lo que fija y guardó la institución
   * @param defaultMaxPages hojas de una organización sin configuración
   * @param propertiesParam bandera del servicio y guarda técnica */
  public NotebookPdfSettingsService(NotebookPdfSettingsPort settingsParam, NotebookCourseSettingsService coursesParam,
      NotebookCourseSettingsPort courseLocksParam, NotebookPdfInstitutions institutionsParam,
      @Value("${llm.agent.notebook.pdf.default-max-pages:10}") int defaultMaxPages,
      NotebookPdfProperties propertiesParam) {
    this.settings = settingsParam;
    this.courses = coursesParam;
    this.courseLocks = courseLocksParam;
    this.institutions = institutionsParam.policies();
    this.institutionRows = institutionsParam.rows();
    this.institutionDefaults = institutionsParam.defaults();
    this.fallback = new Platform(false, defaultMaxPages);
    this.properties = propertiesParam;
  }

  /** Lo técnico, que ni el ADMIN ni el docente cambian.
   * @param serviceEnabled si el PDF existe en el servicio
   * @param technicalMaxPages hojas máximas de cualquier PDF */
  public record Limits(boolean serviceEnabled, int technicalMaxPages) { }

  /** @return la bandera del servicio y la guarda técnica de hojas */
  public Limits limits() {
    return new Limits(properties.enabled(), properties.technicalMaxPages());
  }

  /** Quién apagó el PDF de un curso en el que no rige.
   * @param courseCohortId curso
   * @return {@code ORGANIZATION} si lo apagó el ADMIN; si no, {@code COURSE} */
  public String switchedOffBy(UUID courseCohortId) {
    return platformForCourse(courseCohortId).pdfEnabled() ? "COURSE" : "ORGANIZATION";
  }

  /** @param organizationId organización
   * @return quién y cuándo guardó la fila de la organización, si existe */
  public Optional<NotebookPdfSettingsPort.Saved> platformSaved(UUID organizationId) {
    return settings.platformSaved(organizationId);
  }

  /** Lo que rige para los alumnos del curso.
   * @param enabled si se puede crear PDF
   * @param maxPages hojas máximas cuando paga el curso */
  public record Rules(boolean enabled, int maxPages) { }

  /** @param courseCohortId curso
   * @return lo que rige hoy para los alumnos del curso */
  public Rules rules(UUID courseCohortId) {
    return resolve(platformForCourse(courseCohortId), settings.course(courseCohortId),
        courses.courseKeyOf(courseCohortId) != CourseKey.TEACHER);
  }

  // Lo que ve el docente.
  // - stored: lo que fijó
  // - effective: lo que rige
  // - organization: lo de la organización
  // - organizationMaxFiles: tope de archivos de la organización
  // - maxFiles: tope de archivos que rige
  // - answersWith: TEACHER, INSTITUTION o CUT
  // - editable: si puede cambiarlo
  public record CourseView(Course stored, Rules effective, Platform organization, int organizationMaxFiles,
      int maxFiles, CourseKey answersWith, boolean editable) { }

  /** @param courseCohortId curso
   * @return lo fijado, lo que rige y lo de la organización */
  public CourseView view(UUID courseCohortId) {
    CourseKey key = courses.courseKeyOf(courseCohortId);
    Platform platform = platformForCourse(courseCohortId);
    Course stored = settings.course(courseCohortId);
    return new CourseView(stored, resolve(platform, stored, key != CourseKey.TEACHER), platform,
        institutions.forCourse(courseCohortId).defaults().files().maxFiles(),
        courses.policy(courseCohortId).files().maxFiles(), key, key != CourseKey.CUT);
  }

  /** Reemplaza lo fijado por el docente; un {@code null} toma lo de la organización.
   * @param courseCohortId curso
   * @param change lo nuevo
   * @param actor docente
   * @return cómo queda */
  @Transactional
  public CourseView update(UUID courseCohortId, Course change, UUID actor) {
    return apply(courseCohortId, change, true, actor);
  }

  /** Reemplaza lo del PDF y conserva el tope de archivos guardado.
   * @param courseCohortId curso
   * @param pdfEnabled si se puede crear PDF, o {@code null}
   * @param pdfMaxPages hojas máximas, o {@code null}
   * @param actor docente
   * @return cómo queda */
  @Transactional
  public CourseView updateKeepingFiles(UUID courseCohortId, Boolean pdfEnabled, Integer pdfMaxPages, UUID actor) {
    return apply(courseCohortId, new Course(pdfEnabled, pdfMaxPages, null), false, actor);
  }

  private CourseView apply(UUID courseCohortId, Course requested, boolean filesSent, UUID actor) {
    requireEditable(courseCohortId);
    courseLocks.lock(courseCohortId);
    CourseKey key = requireEditable(courseCohortId);
    // Con el lock tomado: el tope guardado no cambia hasta que esto termine.
    Course change = filesSent ? requested : new Course(requested.pdfEnabled(), requested.pdfMaxPages(),
        settings.course(courseCohortId).maxFiles());
    Platform platform = platformForCourse(courseCohortId);
    requirePositive(change.pdfMaxPages(), PDF_MAX_PAGES);
    requireTechnical(change.pdfMaxPages());
    if (filesSent) {
      requirePositive(change.maxFiles(), MAX_FILES);
    }
    if (Boolean.TRUE.equals(change.pdfEnabled()) && !platform.pdfEnabled()) {
      throw unprocessable(PDF_ENABLED, "La organización no permite crear resúmenes en PDF", Map.of());
    }
    if (key == CourseKey.INSTITUTION) {
      requireAtMost(change.pdfMaxPages(), platform.pdfMaxPages(), PDF_MAX_PAGES);
      if (filesSent) {
        requireAtMost(change.maxFiles(), institutions.forCourse(courseCohortId).defaults().files().maxFiles(),
            MAX_FILES);
      }
    }
    settings.saveCourse(courseCohortId, change, actor);
    return view(courseCohortId);
  }

  /** @param organizationId organización
   * @return lo de la organización; sin configuración guardada, lo del servicio */
  public Platform platform(UUID organizationId) {
    return settings.platform(organizationId).orElse(fallback);
  }

  /** Reemplaza lo de la organización. Si todavía no guardó la configuración del
   * cuaderno, se guarda con lo que rige hoy, así nada más cambia.
   * @param organizationId organización
   * @param change lo nuevo
   * @param actor ADMIN
   * @return cómo queda */
  @Transactional
  public Platform updatePlatform(UUID organizationId, Platform change, UUID actor) {
    if (change.pdfMaxPages() < PdfConfig.MIN_PAGES) {
      throw unprocessable(PDF_MAX_PAGES, "El valor de pdf_max_pages tiene que ser 1 o más",
          Map.of("min", PdfConfig.MIN_PAGES));
    }
    requireTechnical(change.pdfMaxPages());
    if (institutionRows.find(organizationId).isEmpty()) {
      institutionRows.save(organizationId, institutionDefaults.fallback(), actor, false);
    }
    settings.savePlatform(organizationId, change, actor);
    return platform(organizationId);
  }

  /** @param platform lo de la organización
   * @param stored lo que fijó el docente
   * @param restrictOnly si el docente solo puede restringir (no paga él)
   * @return lo que rige */
  static Rules resolve(Platform platform, Course stored, boolean restrictOnly) {
    boolean enabled = platform.pdfEnabled() && !Boolean.FALSE.equals(stored.pdfEnabled());
    int pages = stored.pdfMaxPages() == null ? platform.pdfMaxPages()
        : restrictOnly ? Math.min(stored.pdfMaxPages(), platform.pdfMaxPages()) : stored.pdfMaxPages();
    return new Rules(enabled, pages);
  }

  private Platform platformForCourse(UUID courseCohortId) {
    return settings.platformForCourse(courseCohortId).orElse(fallback);
  }

  private CourseKey requireEditable(UUID courseCohortId) {
    CourseKey key = courses.courseKeyOf(courseCohortId);
    if (key == CourseKey.CUT) {
      throw unprocessable(ANSWERS_WITH, "La política del curso tiene cortado el agente: no se puede cambiar",
          Map.of());
    }
    return key;
  }

  private static void requirePositive(Integer value, String field) {
    if (value != null && value < 1) {
      throw unprocessable(field, "El valor de " + field + " tiene que ser 1 o más", Map.of("min", 1));
    }
  }

  // Ninguna key pasa la guarda técnica: al crear el PDF se recortaría igual.
  private void requireTechnical(Integer value) {
    int max = properties.technicalMaxPages();
    if (value != null && value > max) {
      throw unprocessable(PDF_MAX_PAGES, "pdf_max_pages no puede pasar de " + max + ", la guarda técnica del servicio",
          Map.of("min", PdfConfig.MIN_PAGES, "max", max));
    }
  }

  private static void requireAtMost(Integer value, int max, String field) {
    if (value != null && value > max) {
      throw unprocessable(field, "Con la key de la institución, " + field + " no puede pasar de " + max,
          Map.of("max", max));
    }
  }

  private static RuntimeException unprocessable(String field, String detail, Map<String, Object> params) {
    return CatalogCodes.unprocessable(detail, field, CatalogCodes.VALIDATION_OUT_OF_RANGE, params);
  }
}
