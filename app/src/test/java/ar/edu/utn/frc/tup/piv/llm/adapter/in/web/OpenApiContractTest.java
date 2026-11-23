package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/**
 * H05 (ex-H08)·CA1/CA4: el contrato OpenAPI publicado describe únicamente operaciones que el
 * servicio construyó. Un PR que agregue al contrato una operación sin controller falla acá.
 *
 * <p>Compara el contrato {@code docs/contracts/llm-service.openapi.yaml} con los
 * {@code @RestController} del módulo, sin levantar Spring ni la base. La dirección inversa (rutas
 * construidas que el contrato todavía no documenta) es deuda conocida y está fijada en {@link
 * #UNDOCUMENTED_ROUTE_COUNT_CEILING}: solo puede bajar.
 */
class OpenApiContractTest {

  private static final Path CONTRACT =
      Path.of("..", "docs", "contracts", "llm-service.openapi.yaml");
  private static final String BASE_PACKAGE = "ar.edu.utn.frc.tup.piv.llm";

  /**
   * Rutas del código que el contrato aún no documenta. Solo puede achicarse: no subir este número.
   */
  private static final int UNDOCUMENTED_ROUTE_COUNT_CEILING = 7;

  @Test
  @SuppressWarnings("unchecked")
  void everyOperationInTheContractHasAControllerBehindIt() throws IOException {
    Set<String> declared = contractOperations();
    Set<String> built = controllerOperations();

    Set<String> withoutController = new TreeSet<>(declared);
    withoutController.removeAll(built);

    assertThat(declared).as("el contrato debe declarar operaciones").isNotEmpty();
    assertThat(withoutController)
        .as("operaciones del contrato SIN controller (el contrato solo describe lo construido)")
        .isEmpty();
  }

  @Test
  void reportsBuiltRoutesTheContractDoesNotDocumentYet() throws IOException {
    Set<String> undocumented = new TreeSet<>(controllerOperations());
    undocumented.removeAll(contractOperations());
    System.out.println(
        "[contract] rutas construidas sin documentar: "
            + undocumented.size()
            + "\n  "
            + String.join("\n  ", undocumented));
    assertThat(undocumented.size()).isLessThanOrEqualTo(UNDOCUMENTED_ROUTE_COUNT_CEILING);
  }

  @Test
  @SuppressWarnings("unchecked")
  void byokContractPublished478WithItsChangeEntry() throws IOException {
    Map<String, Object> doc = loadContract();
    Map<String, Object> info = (Map<String, Object>) doc.get("info");

    assertThat(info.get("description").toString())
        .contains("## Cambios de la 4.78.0")
        .contains("## Cambios de la 4.78.1");
  }

  @Test
  @SuppressWarnings("unchecked")
  void helpCenterContractPublished479WithItsChangeEntry() throws IOException {
    Map<String, Object> doc = loadContract();
    Map<String, Object> info = (Map<String, Object>) doc.get("info");

    assertThat(info.get("description").toString()).contains("## Cambios de la 4.79.0");
  }

  // Penalizaciones (registro 2026-11-12) publican la 4.80.0.
  @Test
  @SuppressWarnings("unchecked")
  void penaltiesContractPublished480WithItsChangeEntry() throws IOException {
    Map<String, Object> doc = loadContract();
    Map<String, Object> info = (Map<String, Object>) doc.get("info");

    assertThat(info.get("description").toString()).contains("## Cambios de la 4.80.0");
  }

  // Ayuda con imágenes por paso publicó la 4.81.0; el merge con modos por función publicó la 4.82.0 y las excepciones por curso, la 4.83.x.
  @Test
  @SuppressWarnings("unchecked")
  void stepImagesContractPublished481WithItsChangeEntry() throws IOException {
    Map<String, Object> doc = loadContract();
    Map<String, Object> info = (Map<String, Object>) doc.get("info");

    assertThat(info.get("description").toString())
        .contains("## Cambios de la 4.81.0")
        .contains("## Cambios de la 4.82.0");
  }

  // El merge de develop con modos por función publicó la 4.82.0.
  @Test
  @SuppressWarnings("unchecked")
  void functionModesMergeContractPublished482WithItsChangeEntry() throws IOException {
    Map<String, Object> doc = loadContract();
    Map<String, Object> info = (Map<String, Object>) doc.get("info");

    assertThat(info.get("description").toString())
        .contains("## Cambios de la 4.82.0 (merge de develop en modos por función)");
  }

  // El modo de la cohorte en la posición del alumno publicó la 4.90.0.
  @Test
  @SuppressWarnings("unchecked")
  void studentCreditModeContractPublished490WithItsChangeEntry() throws IOException {
    Map<String, Object> doc = loadContract();
    Map<String, Object> info = (Map<String, Object>) doc.get("info");

    assertThat(info.get("description").toString()).contains("## Cambios de la 4.90.0");
  }

  // Los motivos de rechazo de las solicitudes de aporte publicaron la 4.91.0.
  @Test
  @SuppressWarnings("unchecked")
  void fundingRejectionCodesContractPublished491WithItsChangeEntry() throws IOException {
    Map<String, Object> doc = loadContract();
    Map<String, Object> info = (Map<String, Object>) doc.get("info");

    assertThat(info.get("description").toString()).contains("## Cambios de la 4.91.0");
  }

  // La lectura ADMIN de la economía V2 sin membresía docente publicó la 4.92.0.
  @Test
  @SuppressWarnings("unchecked")
  void adminCreditEconomyReadContractPublished492WithItsChangeEntry() throws IOException {
    Map<String, Object> doc = loadContract();
    Map<String, Object> info = (Map<String, Object>) doc.get("info");

    assertThat(info.get("description").toString()).contains("## Cambios de la 4.92.0");
  }

  @Test
  @SuppressWarnings("unchecked")
  void exposureListingContractPublished493WithWhatTheResolutionNeeds() throws IOException {
    Map<String, Object> doc = loadContract();
    Map<String, Object> info = (Map<String, Object>) doc.get("info");
    assertThat(info.get("description").toString()).contains("## Cambios de la 4.93.0");
    Map<String, Object> paths = (Map<String, Object>) doc.get("paths");
    Map<String, Object> get = (Map<String, Object>) ((Map<String, Object>)
        paths.get("/courses/{course_cohort_id}/ai-budget/exposures")).get("get");
    assertThat(get.get("operationId")).isEqualTo("listAiBudgetExposures");
    Map<String, Object> schema = (Map<String, Object>) ((Map<String, Object>) ((Map<String, Object>)
        ((Map<String, Object>) ((Map<String, Object>) get.get("responses")).get("200")).get("content"))
        .get("application/json")).get("schema");
    Map<String, Object> item = (Map<String, Object>) ((Map<String, Object>)
        ((Map<String, Object>) schema.get("properties")).get("items")).get("items");
    assertThat((java.util.List<String>) item.get("required"))
        .contains("operation_id", "expected_generation", "held_credits", "resolvable", "blocked_by");
  }

  // Tras la 4.84.0 de develop, el cuaderno publicó la 4.85.0 (F1), 4.86.0 (F2), 4.87.0 (F3), 4.88.0 (F5) y 4.89.0 (F7);
  // créditos, la 4.90.0 a la 4.94.0; la 4.95.0 separa al agente del tutor y la 4.96.0 suma la key del docente al agente de código; el corrector de prácticos publica la 4.103.0
  // y la 4.104.0 agrega el alta de la cuenta de ChatGPT del alumno y los modelos de Codex por curso;
  // la 4.105.0 deja responder al agente de código con la key del alumno o del docente en TEACHER_KEY_ONLY;
  // la 4.106.0 suma el alta manual auditada de los límites de un modelo.
  // la 4.106.0 exige que algo pueda atenderlo (key del alumno, del docente o respaldo) para admitirlo.
  // la 4.107.0 suma el cuaderno del alumno; la 4.108.0 suma los interruptores de las keys de alumnos y saca al tutor socrático de esas keys;
  // la 4.109.0 deja ver las fuentes propias del cuaderno.
  // la 4.111.0 guarda la aceptación con la habilitación del modelo, conserva los fijados deshabilitados y afloja el modo en vivo.
  // la 4.114.0 suma la configuración del cuaderno de la organización y la sección Cuaderno del docente.
  @Test
  @SuppressWarnings("unchecked")
  void notebookContractPublished489WithItsChangeEntriesAndRoutes() throws IOException {
    Map<String, Object> doc = loadContract();
    Map<String, Object> info = (Map<String, Object>) doc.get("info");
    Map<String, Object> paths = (Map<String, Object>) doc.get("paths");

    assertThat(info.get("description").toString())
        .contains("## Cambios de la 4.85.0")
        .contains("## Cambios de la 4.86.0")
        .contains("## Cambios de la 4.87.0")
        .contains("## Cambios de la 4.88.0")
        .contains("## Cambios de la 4.89.0")
        .contains("## Cambios de la 4.95.0 (CAMBIA)")
        .contains("## Cambios de la 4.96.0 (aditivo)")
        .contains("## Cambios de la 4.103.0")
        .contains("## Cambios de la 4.104.0 (aditivo)")
        .contains("## Cambios de la 4.105.0 (CAMBIA)")
        .contains("## Cambios de la 4.106.0 (CAMBIA)");
    assertThat(paths).containsKeys(
        "/admin/practical-grader-models", "/admin/courses/{courseId}/practical-grader-budget",
        "/courses/{courseId}/practical-grader-models",
        "/courses/{courseId}/agent/notebook/sources/notes",
        "/courses/{courseId}/agent/notebook/sources/notes/{sourceId}",
        "/courses/{courseId}/agent/notebook/sources/files",
        "/courses/{courseId}/agent/notebook/sources/links",
        "/courses/{courseId}/agent/notebook/sources/{sourceId}",
        "/courses/{courseId}/agent/notebook/sources/{sourceId}/retry",
        "/courses/{courseId}/agent/notebook/conversations",
        "/courses/{courseId}/agent/notebook/conversations/{conversationId}");
    assertThat(paths).containsKeys(
        "/courses/{courseId}/agent/notebook",
        "/courses/{courseId}/agent/notebook/sources",
        "/courses/{courseId}/agent/notebook/messages");
  }

  // El SDD 19 del cuaderno publica la 4.97.0 (F8 y F9: seguridad y perfil del profesor).
  @Test
  @SuppressWarnings("unchecked")
  void notebookTutorProfileContractPublished497WithItsChangeEntryRoutesAndCatalog() throws IOException {
    Map<String, Object> doc = loadContract();
    Map<String, Object> info = (Map<String, Object>) doc.get("info");
    Map<String, Object> paths = (Map<String, Object>) doc.get("paths");

    assertThat(info.get("description").toString()).contains("## Cambios de la 4.97.0");
    for (String path : List.of("/courses/{courseId}/agent/notebook/profile",
        "/courses/{courseId}/agent/notebook/conversations/{conversationId}/profile")) {
      assertThat((Map<String, Object>) paths.get(path)).containsOnlyKeys("get", "put", "delete");
    }
    Map<String, Object> schemas = schemas();
    Map<String, Object> input =
        (Map<String, Object>) ((Map<String, Object>) schemas.get("NotebookTutorProfileInput")).get("properties");
    assertThat(input).containsOnlyKeys("display_name", "tone", "teaching_style", "depth", "answer_length",
        "instructions", "save_as_default");
    assertThat(((Map<String, Object>) input.get("tone")).get("enum"))
        .isEqualTo(List.of("friendly", "formal", "encouraging", "direct"));
    assertThat(((Map<String, Object>) input.get("teaching_style")).get("enum"))
        .isEqualTo(List.of("step_by_step", "examples", "analogies", "socratic"));
    assertThat(((Map<String, Object>) input.get("depth")).get("enum"))
        .isEqualTo(List.of("basic", "intermediate", "advanced"));
    assertThat(((Map<String, Object>) input.get("answer_length")).get("enum")).isEqualTo(List.of("brief", "normal"));
    assertThat(((Map<String, Object>) input.get("instructions")).get("maxLength")).isEqualTo(300);
    assertThat(((Map<String, Object>) input.get("display_name")).get("maxLength")).isEqualTo(40);
    assertThat(((Map<String, Object>) schemas.get("NotebookTutorProfile")).get("required").toString())
        .contains("source", "options", "limits");
  }

  // El SDD 19 del cuaderno publica la 4.98.0 (F10 y F11: resúmenes y preguntas de práctica).
  @Test
  @SuppressWarnings("unchecked")
  void notebookSummariesContractPublished498WithTheSummaryKindTheSaveRouteAndTheGeneratedFlag() throws IOException {
    Map<String, Object> doc = loadContract();
    Map<String, Object> info = (Map<String, Object>) doc.get("info");
    Map<String, Object> paths = (Map<String, Object>) doc.get("paths");

    assertThat(info.get("description").toString()).contains("## Cambios de la 4.98.0");
    assertThat((Map<String, Object>) paths.get(
        "/courses/{courseId}/agent/notebook/messages/{messageId}/save-as-note")).containsOnlyKeys("post");
    Map<String, Object> schemas = schemas();
    Map<String, Object> message =
        (Map<String, Object>) ((Map<String, Object>) schemas.get("AgentChatMessage")).get("properties");
    assertThat(((Map<String, Object>) message.get("kind")).get("enum"))
        .isEqualTo(List.of("material", "course_topic", "small_talk", "off_topic", "summary"));
    Map<String, Object> source =
        (Map<String, Object>) ((Map<String, Object>) schemas.get("NotebookSource")).get("properties");
    assertThat(source).containsKey("generated");
  }

  // 4.131.0 (SDD 22): the plan of each summary, the PDF from a summary and its limits; the PDF is
  // downloaded from the file route of any own source (4.128.0).
  @Test
  @SuppressWarnings("unchecked")
  void notebookSummaryPdfContractPublished4131WithItsRoutesSchemasAndCodes() throws IOException {
    Map<String, Object> doc = loadContract();
    Map<String, Object> paths = (Map<String, Object>) doc.get("paths");

    assertThat(((Map<String, Object>) doc.get("info")).get("description").toString())
        .contains("## Cambios de la 4.131.0");
    assertThat((Map<String, Object>) paths.get("/courses/{courseId}/agent/notebook/messages/{messageId}/summary-plan"))
        .containsOnlyKeys("get", "put");
    assertThat((Map<String, Object>) paths.get("/courses/{courseId}/agent/notebook/messages/{messageId}/summary-pdf"))
        .containsOnlyKeys("post");
    assertThat((Map<String, Object>) paths.get("/courses/{courseId}/agent/notebook/sources/{sourceId}/file"))
        .containsOnlyKeys("get");
    assertThat((Map<String, Object>) paths.get("/courses/{courseId}/agent/notebook/settings/pdf"))
        .containsOnlyKeys("get", "put");
    assertThat((Map<String, Object>) paths.get("/admin/notebook/settings/pdf")).containsOnlyKeys("get", "put");
    Map<String, Object> schemas = schemas();
    assertThat(schemas).containsKeys("NotebookSummaryPlan", "NotebookSummaryPlanInput", "NotebookPdfRequest",
        "NotebookPlatformPdfSettings", "NotebookCoursePdfSettings", "NotebookCoursePdfSettingsInput");
    Map<String, Object> source =
        (Map<String, Object>) ((Map<String, Object>) schemas.get("NotebookSource")).get("properties");
    assertThat(source).containsKeys("page_count", "download_url");
    assertThat((List<String>) ((Map<String, Object>) source.get("kind")).get("enum")).contains("pdf");
    Map<String, Object> message =
        (Map<String, Object>) ((Map<String, Object>) schemas.get("AgentChatMessage")).get("properties");
    assertThat(message).containsKey("plan");
    assertThat(java.nio.file.Files.readString(CONTRACT))
        .contains("LLM_NOTEBOOK_PDF_DISABLED", "LLM_NOTEBOOK_PDF_IN_PROGRESS", "LLM_NOTEBOOK_PDF_NOT_READY",
            "LLM_NOTEBOOK_PLAN_EMPTY", "LLM_NOTEBOOK_PLAN_VERSION_CONFLICT", "LLM_NOTEBOOK_PLAN_NOT_LATEST");
  }

  // 4.116.0 removes the daily steps quota of the assistant: no 429 on the step route.
  @Test
  @SuppressWarnings("unchecked")
  void theAssistantStepRouteHasNoDailyQuotaSince4116() throws IOException {
    Map<String, Object> doc = loadContract();
    Map<String, Object> info = (Map<String, Object>) doc.get("info");
    Map<String, Object> step = (Map<String, Object>) ((Map<String, Object>) ((Map<String, Object>) doc.get("paths"))
        .get("/assistant/steps")).get("post");
    Map<String, Object> responses = (Map<String, Object>) step.get("responses");

    assertThat(info.get("description").toString()).contains("## Cambios de la 4.116.0");
    assertThat(responses).doesNotContainKey("429").containsKeys("200", "409", "422", "424", "503");
    assertThat(step.get("description").toString()).doesNotContain("429");
  }

  // La 4.115.0 publica las mismas reglas para manuales PDF y Markdown, sin cambiar el esquema.
  @Test
  @SuppressWarnings("unchecked")
  void commonManualRulesPublished4115WithoutSchemaChanges() throws IOException {
    Map<String, Object> doc = loadContract();
    String description = ((Map<String, Object>) doc.get("info")).get("description").toString();
    String entry = description.substring(description.indexOf("## Cambios de la 4.115.0 (CAMBIA"),
        description.indexOf("## Cambios de la 4.114.0"));
    Map<String, Object> upload = (Map<String, Object>) ((Map<String, Object>) ((Map<String, Object>) doc.get("paths"))
        .get("/v1/help/manuals")).get("post");
    Map<String, Object> schemas = (Map<String, Object>) ((Map<String, Object>) doc.get("components")).get("schemas");
    Map<String, Object> report = (Map<String, Object>) ((Map<String, Object>) ((Map<String, Object>)
        schemas.get("HelpManualResponse")).get("properties")).get("report");

    assertThat(entry).contains("MANUAL DE USO DE PLATAFORMA PARA", "400", "VALIDATION_ERROR", "report",
        "image_count = 0", "Sin cambios de esquema");
    assertThat(upload.get("description").toString()).contains("mismas reglas y en el pedido", "mismo `detail`");
    assertThat((Map<String, Object>) upload.get("responses")).containsKeys("202", "400", "409", "413")
        .doesNotContainKey("422");
    assertThat(report).containsEntry("$ref", "#/components/schemas/HelpPublishReport");
    assertThat(report.get("description").toString()).contains("PDF");
  }

  // La 4.111.0 documenta la aceptación junto con la habilitación, los fijados conservados y el modo en vivo.
  @Test
  @SuppressWarnings("unchecked")
  void liveModeAcceptanceAndKeptPinsPublished4111() throws IOException {
    Map<String, Object> info = (Map<String, Object>) loadContract().get("info");
    String description = info.get("description").toString();
    String entry = description.substring(description.indexOf("## Cambios de la 4.111.0 (CAMBIA)"),
        description.indexOf("## Cambios de la 4.110.0"));

    assertThat(entry)
        .contains("accepted_for_assisted_levels", "VALIDATION_INVALID_VALUE", "PUT /admin/byok-models")
        .contains("student-key-policy", "valid: false", "conserva")
        .contains("STUDENT_ONLY", "STUDENT_THEN_SYSTEM", "assistant-steps.md");
  }

  // La 4.113.0 suma el catálogo BYOK sin credencial: rutas de admin y de curso, teachers_can_add y course_ids.
  @Test
  @SuppressWarnings("unchecked")
  void byokCatalogWithoutCredentialPublished4113() throws IOException {
    Map<String, Object> doc = loadContract();
    Map<String, Object> paths = (Map<String, Object>) doc.get("paths");
    String description = ((Map<String, Object>) doc.get("info")).get("description").toString();
    String entry = description.substring(description.indexOf("## Cambios de la 4.113.0"),
        description.indexOf("## Cambios de la 4.112.0"));

    assertThat(entry).contains("BYOK_CATALOG_TEACHERS_OFF", "teachers_can_add", "course_ids", "V302",
        "openai-compatible", "admitted-providers");
    assertThat((Map<String, Object>) paths.get("/admin/byok-providers")).containsOnlyKeys("get", "post");
    assertThat((Map<String, Object>) paths.get("/admin/byok-providers/{id}")).containsOnlyKeys("delete");
    assertThat((Map<String, Object>) paths.get("/courses/{courseId}/student-key-catalog")).containsOnlyKeys("get");
    assertThat((Map<String, Object>) paths.get("/courses/{courseId}/student-key-catalog/providers"))
        .containsOnlyKeys("post");
    assertThat((Map<String, Object>) paths.get("/courses/{courseId}/student-key-catalog/providers/{id}"))
        .containsOnlyKeys("delete");
    assertThat((Map<String, Object>) paths.get("/courses/{courseId}/student-key-catalog/models"))
        .containsOnlyKeys("post");
    assertThat((Map<String, Object>) paths.get("/courses/{courseId}/student-key-catalog/models/{deploymentId}"))
        .containsOnlyKeys("delete");
    Map<String, Object> settings = (Map<String, Object>) schemas().get("StudentKeySettings");
    assertThat((List<String>) settings.get("required")).contains("teachers_can_add");
    for (String route : List.of("/me/assistant-key", "/me/assistant-key/{provider}",
        "/me/assistant-key/{provider}/connection-test")) {
      Map<String, Object> operation = ((Map<String, Map<String, Object>>) paths.get(route)).values().iterator().next();
      assertThat(operation.toString()).contains("course_ids");
    }
  }

  // La identidad del material en Cursos (content_id) publica la 4.99.0.
  @Test
  @SuppressWarnings("unchecked")
  void notebookContentIdContractPublished499AsAnOptionalNullableField() throws IOException {
    Map<String, Object> doc = loadContract();
    Map<String, Object> info = (Map<String, Object>) doc.get("info");
    Map<String, Object> source = (Map<String, Object>) schemas().get("NotebookSource");
    Map<String, Object> contentId =
        (Map<String, Object>) ((Map<String, Object>) source.get("properties")).get("content_id");

    // La 4.122.0 (tercera integración con develop) y las entradas previas de nuestra línea siguen en el historial.
    assertThat(info.get("description").toString())
        .contains("## Cambios de la 4.122.0")
        .contains("## Cambios de la 4.121.0")
        .contains("## Cambios de la 4.119.0")
        .contains("## Cambios de la 4.118.0")
        .contains("## Cambios de la 4.117.0")
        .contains("## Cambios de la 4.116.0")
        .contains("## Cambios de la 4.112.0")
        .contains("## Cambios de la 4.110.0")
        .contains("## Cambios de la 4.109.0")
        .contains("## Cambios de la 4.108.0").contains("## Cambios de la 4.107.0")
        .contains("## Cambios de la 4.106.0")
        .contains("## Cambios de la 4.105.0").contains("## Cambios de la 4.104.0").contains("## Cambios de la 4.103.0")
        .contains("## Cambios de la 4.113.0")
        .contains("## Cambios de la 4.102.0");
    assertThat(contentId.get("type")).isEqualTo("string");
    assertThat(contentId.get("nullable")).isEqualTo(true);
    assertThat((List<String>) source.get("required")).doesNotContain("content_id");
  }

  // La 4.107.0 suma el efecto del paquete docente como campo opcional de la métrica y de la vista previa.
  @Test
  @SuppressWarnings("unchecked")
  void calibrationEffectIsAnOptionalAdditiveField() throws IOException {
    Map<String, Object> effect = (Map<String, Object>) schemas().get("CalibrationEffect");
    Map<String, Object> properties = (Map<String, Object>) effect.get("properties");
    Map<String, Object> verdict = (Map<String, Object>) properties.get("verdict");
    Map<String, Object> measurement = (Map<String, Object>) schemas().get("CalibrationEffectMeasurement");

    assertThat((List<String>) verdict.get("enum")).containsExactly("ACERCA", "SIN_EFECTO", "ALEJA");
    assertThat((List<String>) effect.get("required")).containsExactly("with", "without", "difference", "verdict");
    assertThat((List<String>) measurement.get("required")).containsExactly("distance");
    for (String owner : List.of("CalibrationMetricsResponse", "ActivationPreview")) {
      Map<String, Object> schema = (Map<String, Object>) schemas().get(owner);
      assertThat((Map<String, Object>) schema.get("properties")).containsKey("effect");
      assertThat((List<String>) schema.get("required")).doesNotContain("effect");
    }
  }

  // Ver las fuentes propias del cuaderno publica la 4.109.0: url de links y videos, y el texto leído.
  @Test
  @SuppressWarnings("unchecked")
  void notebookOwnSourceViewContractPublished4109WithTheUrlAndTheTextRoute() throws IOException {
    Map<String, Object> doc = loadContract();
    Map<String, Object> info = (Map<String, Object>) doc.get("info");
    Map<String, Object> paths = (Map<String, Object>) doc.get("paths");
    Map<String, Object> source = (Map<String, Object>) schemas().get("NotebookSource");
    Map<String, Object> url = (Map<String, Object>) ((Map<String, Object>) source.get("properties")).get("url");
    Map<String, Object> text = (Map<String, Object>) schemas().get("NotebookSourceText");

    assertThat(info.get("description").toString()).contains("## Cambios de la 4.109.0");
    assertThat(url.get("nullable")).isEqualTo(true);
    assertThat((List<String>) source.get("required")).doesNotContain("url");
    assertThat((Map<String, Object>) paths.get("/courses/{courseId}/agent/notebook/sources/{sourceId}/text"))
        .containsOnlyKeys("get");
    assertThat((List<String>) text.get("required")).containsExactly("id", "name", "kind", "state", "pages");
  }

  // La 4.109.0 también saca la conversación por defecto implícita y deja fijar conversaciones.
  @Test
  @SuppressWarnings("unchecked")
  void notebookConversationsPublished4109WithoutTheDefaultAndWithPins() throws IOException {
    Map<String, Object> doc = loadContract();
    Map<String, Object> paths = (Map<String, Object>) doc.get("paths");
    Map<String, Object> conversation = (Map<String, Object>) schemas().get("NotebookConversation");
    Map<String, Object> pinnedAt =
        (Map<String, Object>) ((Map<String, Object>) conversation.get("properties")).get("pinned_at");

    assertThat(((Map<String, Object>) doc.get("info")).get("description").toString())
        .contains("## Cambios de la 4.109.0 (CAMBIA").contains("V300").contains("Conversación general");
    assertThat(pinnedAt.get("nullable")).isEqualTo(true);
    assertThat((List<String>) conversation.get("required")).doesNotContain("pinned_at");
    assertThat((Map<String, Object>) paths.get("/courses/{courseId}/agent/notebook/conversations/{conversationId}/pin"))
        .containsOnlyKeys("put", "delete");
  }

  // La configuración del cuaderno de la organización (V303) publica la 4.114.0.
  @Test
  @SuppressWarnings("unchecked")
  void notebookInstitutionSettingsPublished4114WithTheAdminRouteAndStrictBody() throws IOException {
    Map<String, Object> doc = loadContract();
    Map<String, Object> paths = (Map<String, Object>) doc.get("paths");
    Map<String, Object> input = (Map<String, Object>) schemas().get("NotebookInstitutionSettingsInput");
    Map<String, Object> teacher = (Map<String, Object>) schemas().get("NotebookInstitutionTeacherLimits");
    Map<String, Object> questions =
        (Map<String, Object>) ((Map<String, Object>) teacher.get("properties")).get("questions");

    assertThat(((Map<String, Object>) doc.get("info")).get("description").toString())
        .contains("## Cambios de la 4.114.0").contains("V303").contains("/admin/notebook/settings");
    assertThat((Map<String, Object>) paths.get("/admin/notebook/settings")).containsOnlyKeys("get", "put");
    assertThat(input.get("additionalProperties")).isEqualTo(false);
    assertThat((List<String>) input.get("required")).containsExactly("notebook_enabled", "student_key_enabled",
        "questions", "files", "teacher_limits");
    assertThat((Map<String, Object>) input.get("properties")).doesNotContainKey("price_credits");
    assertThat((List<String>) questions.get("required")).containsExactly("daily", "weekly", "monthly");
  }

  // La sección Cuaderno del docente (V304) publica la 4.114.0 junto con la de la organización: reinicio, interruptores y key.
  @Test
  @SuppressWarnings("unchecked")
  void notebookCourseSectionPublished4114WithTheScheduleSwitchesAndKey() throws IOException {
    Map<String, Object> doc = loadContract();
    Map<String, Object> input = (Map<String, Object>) ((Map<String, Object>) schemas()
        .get("NotebookCourseSettingsInput")).get("properties");
    Map<String, Object> settings = (Map<String, Object>) schemas().get("NotebookCourseSettings");

    assertThat(((Map<String, Object>) doc.get("info")).get("description").toString())
        .contains("## Cambios de la 4.114.0").contains("V304");
    assertThat(input).containsKeys("reset_day", "reset_hour", "reset_minute", "notebook_enabled",
        "student_key_enabled").doesNotContainKey("price_credits");
    assertThat((List<String>) settings.get("required")).contains("answers_with", "editable",
        "upload_limit_mb", "reset_hour", "reset_minute");
  }

  // El tope de links y notas (V305) publica la 4.118.0 en el ADMIN, el curso y los techos.
  @Test
  @SuppressWarnings("unchecked")
  void notebookLinksAndNotesTopPublished4118ForTheAdminAndTheCourse() throws IOException {
    Map<String, Object> doc = loadContract();
    String description = ((Map<String, Object>) doc.get("info")).get("description").toString();
    Map<String, Object> files = (Map<String, Object>) schemas().get("NotebookInstitutionFiles");
    Map<String, Object> teacher = (Map<String, Object>) schemas().get("NotebookInstitutionTeacherLimits");
    Map<String, Object> input = (Map<String, Object>) ((Map<String, Object>) schemas()
        .get("NotebookCourseSettingsInput")).get("properties");
    Map<String, Object> settings = (Map<String, Object>) schemas().get("NotebookCourseSettings");

    assertThat(description).contains("## Cambios de la 4.118.0").contains("V305").contains("max_links_and_notes")
        .contains("V306");
    assertThat((List<String>) files.get("required")).contains("max_links_and_notes");
    assertThat((List<String>) teacher.get("required")).contains("max_links_and_notes");
    assertThat(input).containsKey("max_links_and_notes");
    assertThat((List<String>) settings.get("required")).contains("max_links_and_notes");
    assertThat((List<String>) ((Map<String, Object>) schemas().get("NotebookCeilings")).get("required"))
        .contains("max_links_and_notes");
  }

  // Topes de archivos del cuaderno por curso (V293) publican la 4.107.0.
  @Test
  @SuppressWarnings("unchecked")
  void notebookFileTopsPublished4107WithTheTeacherRouteTheLimitAndTheNewCode() throws IOException {
    Map<String, Object> doc = loadContract();
    Map<String, Object> paths = (Map<String, Object>) doc.get("paths");
    Map<String, Object> route = (Map<String, Object>) paths.get("/courses/{courseId}/agent/notebook/settings");
    Map<String, Object> limits = (Map<String, Object>) schemas().get("NotebookLimits");
    Map<String, Object> settings = (Map<String, Object>) schemas().get("NotebookCourseSettings");

    assertThat(((Map<String, Object>) doc.get("info")).get("description").toString())
        .contains("## Cambios de la 4.107.0");
    assertThat(route).containsKeys("get", "put", "delete");
    assertThat((Map<String, Object>) limits.get("properties")).containsKeys("max_files", "max_links_and_notes");
    assertThat((List<String>) settings.get("required"))
        .contains("max_file_mb", "max_files", "effective", "defaults", "ceilings");
    assertThat((List<String>) ((Map<String, Object>) schemas().get("LlmErrorCode")).get("enum"))
        .contains("LLM_NOTEBOOK_FILE_LIMIT_REACHED", "LLM_NOTEBOOK_INTERACTION_LIMIT_REACHED", "LLM_STUDENT_KEY_FAILED");
    Map<String, Object> info = (Map<String, Object>) schemas().get("NotebookInfo");
    assertThat((Map<String, Object>) info.get("properties")).containsKeys("usage", "credits", "key");
    assertThat((List<String>) settings.get("required")).contains("interaction_limit", "interaction_period");
    assertThat((Map<String, Object>) ((Map<String, Object>) schemas().get("NotebookKey")).get("properties"))
        .containsKeys("source", "has_key", "applicable", "reason", "course_providers");
    assertThat((Map<String, Object>) ((Map<String, Object>) schemas().get("NotebookCeilings")).get("properties"))
        .containsKeys("interaction_limit", "interaction_limits");
  }

  // BYOK con cualquier proveedor publica la 4.84.0 (después de la 4.83.x de excepciones por curso y antes del cuaderno).
  @Test
  @SuppressWarnings("unchecked")
  void byokAnyProviderContractPublished484WithItsChangeEntry() throws IOException {
    Map<String, Object> doc = loadContract();
    Map<String, Object> info = (Map<String, Object>) doc.get("info");

    assertThat(info.get("description").toString()).contains("## Cambios de la 4.84.0");
    Map<String, Object> schemas = schemas();
    Map<String, Object> model = (Map<String, Object>) ((Map<String, Object>) schemas.get("ByokModel")).get("properties");
    assertThat(model).containsKeys("retention_class", "accepted_for_assisted_levels", "accepted_by", "accepted_at",
        "probe_mode", "provider_label");
    Map<String, Object> provider = (Map<String, Object>) ((Map<String, Object>) ((Map<String, Object>) schemas
        .get("StudentAssistantKey")).get("properties")).get("provider");
    assertThat(provider).doesNotContainKey("enum");
    assertThat(provider.get("pattern")).isEqualTo("^[a-z0-9-]{1,32}$");
  }

  // La reposición de cupos de Mercado B8 y las lecturas docentes de cupos publican la 4.94.0 (la vigente es la 4.103.0).
  @Test
  @SuppressWarnings("unchecked")
  void marketPoolReplenishmentContractPublished494WithTheTeacherRoutes() throws IOException {
    Map<String, Object> doc = loadContract();
    Map<String, Object> info = (Map<String, Object>) doc.get("info");
    assertThat(info.get("description").toString()).contains("## Cambios de la 4.94.0")
        .contains("insufficient_cohort_capacity", "capacity_pool_version_conflict");
    Map<String, Object> paths = (Map<String, Object>) doc.get("paths");
    assertThat(paths).containsKeys("/v2/credits/courses/{course}/market/pools/{capacity_pool_id}",
        "/v2/credits/courses/{course}/market/pools/{capacity_pool_id}/replenishments");
  }

  @Test
  @SuppressWarnings("unchecked")
  void attemptModeIsAnOpenStringAndTheStudentKeyBodiesAreStrict() throws IOException {
    Map<String, Object> schemas = schemas();
    Map<String, Object> context = (Map<String, Object>) schemas.get("AssistantAttemptContext");
    Map<String, Object> attemptMode =
        (Map<String, Object>) ((Map<String, Object>) context.get("properties")).get("attempt_mode");

    assertThat(attemptMode.get("type")).isEqualTo("string");
    assertThat(attemptMode).doesNotContainKey("enum");
    assertThat(attemptMode.get("description").toString()).contains("PRACTICE", "ASSESSMENT");
    assertThat(((Map<String, Object>) schemas.get("StudentAssistantKeyInput")).get("additionalProperties"))
        .isEqualTo(false);
    assertThat(((Map<String, Object>) schemas.get("StudentAssistantKeyTestInput")).get("additionalProperties"))
        .isEqualTo(false);
    assertThat(((Map<String, Object>) schemas.get("StudentAssistantKeyOrderInput")).get("additionalProperties"))
        .isEqualTo(false);
  }

  @Test
  @SuppressWarnings("unchecked")
  void theStepProblemsAreDeclaredAndNextTurnSourceReplacesFallbackNextTurn() throws IOException {
    Map<String, Object> schemas = schemas();

    assertThat(schemas)
        .containsKeys(
            "StudentKeyProblem",
            "TokenCapProblem",
            "FunctionGateProblem",
            "ClassifierUnavailableProblem",
            "StudentKeyRateLimitProblem",
            "NextTurnSource",
            "SkippedKey",
            "EffectiveReason");
    assertThat(schemas).doesNotContainKey("AssistantStudentKeyProblem");
    assertThat(((Map<String, Object>) schemas.get("StudentKeyProblem")).get("required").toString())
        .contains("next_turn_source");
    assertThat(((Map<String, Object>) schemas.get("ClassifierUnavailableProblem")).toString())
        .contains("LLM_ASSISTANT_CLASSIFIER_UNAVAILABLE", "ASSISTANT_CLASSIFIER_UNAVAILABLE");
    assertThat(Files.readString(CONTRACT)).doesNotContain("fallback_next_turn");
  }

  @Test
  @SuppressWarnings("unchecked")
  void theByokRoutesAreInTheContract() throws IOException {
    Set<String> declared = contractOperations();

    assertThat(declared)
        .contains(
            "PUT /api/llm/me/assistant-key/order",
            "GET /api/llm/me/assistant-key/courses",
            "GET /api/llm/courses/{}/student-key-policy/provider-impact",
            "GET /api/llm/admin/function-modes",
            "PUT /api/llm/admin/function-modes/{}",
            "GET /api/llm/admin/byok-models",
            "PUT /api/llm/admin/byok-models");
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> schemas() throws IOException {
    return (Map<String, Object>)
        ((Map<String, Object>) loadContract().get("components")).get("schemas");
  }

  private static Map<String, Object> loadContract() throws IOException {
    try (InputStream in = Files.newInputStream(CONTRACT)) {
      LoaderOptions options = new LoaderOptions();
      options.setAllowDuplicateKeys(false);
      return new Yaml(new SafeConstructor(options)).load(in);
    }
  }

  @SuppressWarnings("unchecked")
  private static Set<String> contractOperations() throws IOException {
    Map<String, Object> doc;
    try (InputStream in = Files.newInputStream(CONTRACT)) {
      LoaderOptions options = new LoaderOptions();
      options.setAllowDuplicateKeys(false);
      doc = new Yaml(new SafeConstructor(options)).load(in);
    }
    String server =
        ((Map<String, Object>) ((java.util.List<?>) doc.get("servers")).get(0))
            .get("url")
            .toString();
    Set<String> operations = new TreeSet<>();
    ((Map<String, Map<String, Object>>) doc.get("paths"))
        .forEach(
            (path, item) ->
                item.keySet().stream()
                    .filter(k -> Set.of("get", "post", "put", "patch", "delete").contains(k))
                    .forEach(
                        method ->
                            operations.add(method.toUpperCase() + " " + normalize(server + path))));
    return operations;
  }

  private static Set<String> controllerOperations() {
    StandardEnvironment env = new StandardEnvironment();
    // Las rutas apagadas por flag (el pedido de generación, EP-11·H01, y el corrector de preguntas
    // abiertas, LLM-EP12-H01, el asistente del evaluador del tutor y la inferencia de prácticos) se
    // cuentan como construidas: el contrato las describe aunque el flag esté apagado por defecto.
    env.getPropertySources()
        .addFirst(
            new MapPropertySource(
                "test",
                Map.of(
                    "app.api.private-path", "/api/llm",
                    "llm.generator.jobs.enabled", "true",
                    "llm.open-answer.enabled", "true",
                    "llm.inference.practical.enabled", "true")));
    ClassPathScanningCandidateComponentProvider scanner =
        new ClassPathScanningCandidateComponentProvider(false);
    scanner.setEnvironment(env);
    scanner.addIncludeFilter(new AnnotationTypeFilter(RestController.class));
    Set<String> operations = new TreeSet<>();
    for (BeanDefinition definition : scanner.findCandidateComponents(BASE_PACKAGE)) {
      Class<?> controller = classOf(definition.getBeanClassName());
      RequestMapping classMapping =
          AnnotatedElementUtils.findMergedAnnotation(controller, RequestMapping.class);
      String[] bases =
          classMapping == null || classMapping.path().length == 0
              ? new String[] {""}
              : classMapping.path();
      for (Method method : controller.getDeclaredMethods()) {
        RequestMapping mapping =
            AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class);
        if (mapping == null) {
          continue;
        }
        String[] paths = mapping.path().length == 0 ? new String[] {""} : mapping.path();
        for (String base : bases) {
          for (String path : paths) {
            for (RequestMethod verb : mapping.method()) {
              operations.add(
                  verb.name()
                      + " "
                      + normalize(env.resolvePlaceholders(base) + env.resolvePlaceholders(path)));
            }
          }
        }
      }
    }
    return operations;
  }

  private static String normalize(String path) {
    String slashed = path.replaceAll("/{2,}", "/");
    String noTrailing =
        slashed.length() > 1 && slashed.endsWith("/")
            ? slashed.substring(0, slashed.length() - 1)
            : slashed;
    return noTrailing.replaceAll("\\{[^/}]+}", "{}");
  }

  private static Class<?> classOf(String name) {
    try {
      return Class.forName(name);
    } catch (ClassNotFoundException e) {
      throw new IllegalStateException(e);
    }
  }
}
