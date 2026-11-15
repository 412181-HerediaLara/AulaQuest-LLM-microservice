package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.studentkey;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokModelPort.ByokModel;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokModelPort.Mark;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort.FunctionModel;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort.StoredKey;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.CourseStudentKeyPolicyService.KeyReport;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.CourseStudentKeyPolicyService.LevelState;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.CourseStudentKeyPolicyService.ModelChoice;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.CourseStudentKeyPolicyService.PinnedView;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.CourseStudentKeyPolicyService.PolicyView;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.CourseStudentKeyPolicyService.StudentKeyStatus;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.SkippedKey;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentAssistantKeyService.Overview;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentKeyCourseViewService.CourseView;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentKeyCourseViewService.LevelView;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentKeyCourseViewService.View;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentKeyProvider;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

/** Formas de cable de la key propia del alumno y de la política del curso.
 * Ninguna respuesta lleva la key: solo la máscara y el estado. */
public final class StudentKeyDtos {
  /** Largo máximo del nombre de un campo desconocido al informarlo. */
  private static final int MAX_FIELD_NAME = 64;
  /** Nombre en el cable del modo de práctica. */
  static final String PRACTICE_MODE = "practice_mode";
  /** Nombre JSON del despliegue. */
  static final String DEPLOYMENT_ID = "deployment_id";
  /** Nombre JSON del curso. */
  static final String COURSE_ID = "course_id";
  /** Campo de la versión del consentimiento. */
  static final String CONSENT_VERSION = "consent_version";

  private StudentKeyDtos() { }

  /** @param name nombre de campo recibido
   * @return el nombre, acotado para informarlo */
  static String clip(String name) {
    return name.length() > MAX_FIELD_NAME ? name.substring(0, MAX_FIELD_NAME) : name;
  }

  /** Cuerpo que rechaza los campos que no conoce, en vez de ignorarlos: el
   * alumno no puede mandar una URL ni una configuración. */
  static class StrictBody {
    /** Nombres de los campos desconocidos que llegaron. */
    private final Set<String> unknown = new TreeSet<>();

    /** @param name campo desconocido
     * @param value su valor, que se descarta */
    @JsonAnySetter
    void unknownField(String name, Object value) {
      unknown.add(clip(name));
    }

    /** Falla con 400 si el cuerpo trajo campos que no se aceptan. */
    void rejectUnknownFields() {
      if (!unknown.isEmpty()) {
        throw CatalogCodes.invalid("El cuerpo tiene campos que no se aceptan.", unknown.iterator().next(),
            CatalogCodes.VALIDATION_INVALID_VALUE, Map.of());
      }
    }
  }

  /** Alta o rotación de la key. Su {@code toString} no muestra la key. */
  public static final class SaveKeyRequest extends StrictBody {
    /** Key del alumno. */
    @JsonProperty("api_key")
    private String apiKey;
    /** Versión del consentimiento aceptada. */
    @JsonProperty(CONSENT_VERSION)
    private String consentVersion;
    /** Si aceptó. */
    @JsonProperty("consent_accepted")
    private Boolean consentAccepted;

    /** @return la key, solo para guardarla */
    String secret() {
      return apiKey;
    }

    /** @return versión aceptada */
    String consent() {
      return consentVersion;
    }

    /** @return si aceptó el consentimiento */
    boolean accepted() {
      return Boolean.TRUE.equals(consentAccepted);
    }

    @Override
    public String toString() {
      return "SaveKeyRequest[apiKey=***, consentVersion=" + consentVersion + ", consentAccepted=" + consentAccepted + "]";
    }
  }

  /** Prueba de conexión: con {@code api_key} prueba esa key, sin ella la guardada. */
  public static final class TestKeyRequest extends StrictBody {
    /** Key a probar sin guardarla. */
    @JsonProperty("api_key")
    private String apiKey;

    /** @return la key a probar, o {@code null} */
    String secret() {
      return apiKey;
    }

    @Override
    public String toString() {
      return "TestKeyRequest[apiKey=***]";
    }
  }

  /** Orden de las keys: los proveedores, del principal al respaldo. */
  public static final class OrderKeysRequest extends StrictBody {
    /** Proveedores de las keys guardadas. */
    @JsonProperty("providers")
    private List<String> providerOrder;

    /** @return los proveedores en orden, o {@code null} si no vinieron */
    List<String> providers() {
      return providerOrder;
    }
  }

  /** @param provider nombre público
   * @param label nombre para mostrar */
  public record AdmittedProvider(String provider, String label) {
    static AdmittedProvider from(StudentKeyProvider source) {
      return new AdmittedProvider(source.id(), source.label());
    }
  }

  // Una key del alumno: lleva la máscara, nunca la key.
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record KeyItem(String provider, @JsonProperty("masked_key") String maskedKey, String status, int priority,
      @JsonProperty("last_failure_reason") String lastFailureReason,
      @JsonProperty("last_failure_at") Instant lastFailureAt,
      @JsonProperty(CONSENT_VERSION) String consentVersion, @JsonProperty("created_at") Instant createdAt,
      @JsonProperty("rotated_at") Instant rotatedAt, @JsonProperty("last_used_at") Instant lastUsedAt) {
    static KeyItem from(StoredKey key) {
      return new KeyItem(key.provider(), key.mask(), key.status(), key.priority(), key.lastFailureReason(),
          key.lastFailureAt(),
          key.consentVersion(), key.createdAt(), key.rotatedAt(), key.lastUsedAt());
    }
  }

  /** @param admittedProviders proveedores admitidos
   * @param consentVersion consentimiento vigente
   * @param keys keys del alumno */
  public record KeyOverview(@JsonProperty("admitted_providers") List<AdmittedProvider> admittedProviders,
      @JsonProperty(CONSENT_VERSION) String consentVersion, List<KeyItem> keys) {
    static KeyOverview from(Overview overview) {
      return new KeyOverview(overview.admitted().stream().map(AdmittedProvider::from).toList(),
          overview.consentVersion(), overview.keys().stream().map(KeyItem::from).toList());
    }
  }

  /** @param ok si el proveedor aceptó la key
   * @param latencyMs latencia del proveedor */
  public record TestResult(boolean ok, @JsonProperty("latency_ms") long latencyMs) { }

  /** @param provider nombre público
   * @param function {@code tutor} o {@code code_agent}
   * @param deploymentId despliegue del sistema
   * @param modelId modelo
   * @param displayName nombre para mostrar, solo en los disponibles
   * @param valid solo en los fijados: si el modelo sigue habilitado para esa función */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public record ModelItem(String provider, String function, @JsonProperty(DEPLOYMENT_ID) UUID deploymentId,
      @JsonProperty("model_id") String modelId, @JsonProperty("display_name") String displayName,
      Boolean valid) {
    static ModelItem from(PinnedView view) {
      var pin = view.pin();
      return new ModelItem(pin.provider(), pin.function(), pin.deploymentId(), pin.modelId(), null, view.valid());
    }

    static ModelItem from(FunctionModel model) {
      return new ModelItem(model.provider(), model.function(), model.deploymentId(), model.modelId(),
          model.displayName(), null);
    }
  }

  // - provider: nombre público
  // - function: {@code tutor} o {@code code_agent}; ausente equivale a {@code
  //   code_agent}
  // - deploymentId: despliegue elegido
  public record ModelRequest(String provider, String function,
      @JsonProperty(DEPLOYMENT_ID) UUID deploymentId) {
    ModelChoice toChoice() {
      return new ModelChoice(provider, function, deploymentId);
    }
  }

  /** Marca BYOK de un modelo, tal como la manda el ADMIN.
   * @param deploymentId despliegue del sistema
   * @param tutorEnabled habilitado para el tutor
   * @param codeAgentEnabled habilitado para Ask y Agent */
  public record ByokMarkRequest(@JsonProperty(DEPLOYMENT_ID) UUID deploymentId,
      @JsonProperty("tutor_enabled") boolean tutorEnabled,
      @JsonProperty("code_agent_enabled") boolean codeAgentEnabled) {
    Mark toMark() {
      return new Mark(deploymentId, tutorEnabled, codeAgentEnabled);
    }
  }

  /** @param models marcas a dejar; los modelos que no vienen quedan sin marca */
  public record ByokModelsRequest(List<ByokMarkRequest> models) { }

  /** Alta de un modelo de Codex en el catálogo BYOK.
   * @param provider proveedor del catálogo; solo {@code chatgpt-codex}
   * @param modelId identificador del modelo en el proveedor */
  public record CatalogModelRequest(String provider, @JsonProperty("model_id") String modelId) { }

  /** @param deploymentId despliegue del sistema
   * @param provider proveedor del catálogo
   * @param modelId modelo
   * @param displayName nombre para mostrar
   * @param tutorEnabled habilitado para el tutor
   * @param codeAgentEnabled habilitado para Ask y Agent */
  public record ByokModelItem(@JsonProperty(DEPLOYMENT_ID) UUID deploymentId, String provider,
      @JsonProperty("model_id") String modelId, @JsonProperty("display_name") String displayName,
      @JsonProperty("tutor_enabled") boolean tutorEnabled,
      @JsonProperty("code_agent_enabled") boolean codeAgentEnabled) {
    static ByokModelItem from(ByokModel model) {
      return new ByokModelItem(model.deploymentId(), model.provider(), model.modelId(), model.displayName(),
          model.tutorEnabled(), model.codeAgentEnabled());
    }
  }

  /** @param models modelos del sistema con sus dos marcas */
  public record ByokModelsResponse(List<ByokModelItem> models) {
    static ByokModelsResponse from(List<ByokModel> models) {
      return new ByokModelsResponse(models.stream().map(ByokModelItem::from).toList());
    }
  }

  /** Cambio de política. {@code assessment_mode} solo admite {@code SYSTEM_ONLY}.
   * @param practiceMode modo de práctica
   * @param assessmentMode modo de evaluación si se envía
   * @param models modelos a fijar */
  public record PolicyRequest(@JsonProperty(PRACTICE_MODE) String practiceMode,
      @JsonProperty("assessment_mode") String assessmentMode, List<ModelRequest> models) { }

  // Política del curso, con los modelos fijados y los disponibles.
  public record PolicyResponse(@JsonProperty(COURSE_ID) UUID courseId, boolean configured,
      @JsonProperty(PRACTICE_MODE) String practiceMode, @JsonProperty("assessment_mode") String assessmentMode,
      List<ModelItem> models, @JsonProperty("available_models") List<ModelItem> availableModels,
      @JsonProperty("admitted_providers") List<String> admittedProviders,
      @JsonProperty("updated_at") Instant updatedAt, @JsonProperty("updated_by") UUID updatedBy,
      List<EffectiveItem> effective) {
    static PolicyResponse from(PolicyView view) {
      var policy = view.policy();
      return new PolicyResponse(view.courseId(), view.configured(), view.practiceMode(), "SYSTEM_ONLY",
          view.pinned().stream().map(ModelItem::from).toList(),
          view.enabled().stream().map(ModelItem::from).toList(), view.admittedProviders(),
          policy == null ? null : policy.updatedAt(), policy == null ? null : policy.updatedBy(),
          view.effective().stream().map(EffectiveItem::from).toList());
    }
  }

  /** @param assistance nivel de asistencia
   * @param function función que lo sirve
   * @param available si responde
   * @param reason por qué no responde; {@code null} si responde */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record EffectiveItem(String assistance, String function, boolean available, String reason) {
    static EffectiveItem from(LevelState level) {
      return new EffectiveItem(level.assistance(), level.function(), level.available(), level.reason());
    }
  }

  /** @param courseId curso
   * @param provider proveedor consultado
   * @param primaryCount alumnos del padrón que lo tienen como key principal
   * @param backupCount alumnos del padrón que lo tienen como respaldo */
  public record ProviderImpactResponse(@JsonProperty(COURSE_ID) UUID courseId, String provider,
      @JsonProperty("primary_count") int primaryCount, @JsonProperty("backup_count") int backupCount) { }

  /** @param studentId alumno
   * @param status {@code CONFIGURED}, {@code FAILING} o {@code MISSING}
   * @param providers proveedores de sus keys */
  public record StudentStatusItem(@JsonProperty("student_id") UUID studentId, String status, List<String> providers) {
    static StudentStatusItem from(StudentKeyStatus status) {
      return new StudentStatusItem(status.studentId(), status.status(), status.providers());
    }
  }

  /** @param courseId curso
   * @param practiceMode modo de práctica vigente
   * @param students estado de cada alumno
   * @param total alumnos consultados
   * @param withoutKey alumnos sin key
   * @param failing alumnos con keys fallidas */
  public record KeyReportResponse(@JsonProperty(COURSE_ID) UUID courseId,
      @JsonProperty(PRACTICE_MODE) String practiceMode, List<StudentStatusItem> students, int total,
      @JsonProperty("without_key") int withoutKey, int failing) {
    static KeyReportResponse from(UUID courseId, KeyReport report) {
      return new KeyReportResponse(courseId, report.practiceMode(),
          report.students().stream().map(StudentStatusItem::from).toList(), report.students().size(),
          report.withoutKey(), report.failing());
    }
  }

  /** @param courseId curso
   * @param practiceMode modo de práctica */
  public record ModeResponse(@JsonProperty(COURSE_ID) UUID courseId,
      @JsonProperty(PRACTICE_MODE) String practiceMode) { }

  /** @param offeredProviders proveedores que admite al menos uno de los cursos
   * @param courses cursos del alumno en la organización */
  public record CourseViewResponse(@JsonProperty("offered_providers") List<String> offeredProviders,
      List<CourseItem> courses) {
    static CourseViewResponse from(View view) {
      return new CourseViewResponse(view.offeredProviders(), view.courses().stream().map(CourseItem::from).toList());
    }
  }

  /** @param courseId curso
   * @param practiceMode modo de práctica
   * @param admittedProviders proveedores que el curso admite
   * @param levels los tres niveles */
  public record CourseItem(@JsonProperty(COURSE_ID) UUID courseId, @JsonProperty(PRACTICE_MODE) String practiceMode,
      @JsonProperty("admitted_providers") List<String> admittedProviders, List<CourseLevelItem> levels) {
    static CourseItem from(CourseView course) {
      return new CourseItem(course.courseId(), course.practiceMode(), course.admittedProviders(),
          course.levels().stream().map(CourseLevelItem::from).toList());
    }
  }

  /** @param assistance nivel
   * @param source fuente del próximo turno
   * @param provider proveedor de la key que se usaría, o null
   * @param skippedKeys keys saltadas y por qué
   * @param unavailableReason por qué la función no responde, o null */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record CourseLevelItem(String assistance, String source, String provider,
      @JsonProperty("skipped_keys") List<SkippedKeyItem> skippedKeys,
      @JsonProperty("unavailable_reason") String unavailableReason) {
    static CourseLevelItem from(LevelView level) {
      return new CourseLevelItem(level.assistance(), level.source().name(), level.provider(),
          level.skippedKeys().stream().map(SkippedKeyItem::from).toList(), level.unavailableReason());
    }
  }

  /** @param provider proveedor de la key saltada
   * @param reason motivo */
  public record SkippedKeyItem(String provider, String reason) {
    static SkippedKeyItem from(SkippedKey skipped) {
      return new SkippedKeyItem(skipped.provider(), skipped.reason());
    }
  }

  /** Inicio de la conexión de la cuenta de ChatGPT. */
  public static final class DeviceAuthorizationRequest extends StrictBody {
    /** Versión del consentimiento aceptada. */
    @JsonProperty(CONSENT_VERSION)
    private String consentVersion;
    /** Si aceptó. */
    @JsonProperty("consent_accepted")
    private Boolean consentAccepted;

    /** @return versión aceptada */
    String consent() {
      return consentVersion;
    }

    /** @return si aceptó el consentimiento */
    boolean accepted() {
      return Boolean.TRUE.equals(consentAccepted);
    }
  }

  /** Consulta del estado de la conexión de la cuenta de ChatGPT. */
  public static final class DevicePollRequest extends StrictBody {
    /** Handle sellado que devolvió el inicio. */
    @JsonProperty("login_handle")
    private String loginHandle;

    /** @return el handle sellado */
    String handle() {
      return loginHandle;
    }

    @Override
    public String toString() {
      return "DevicePollRequest[loginHandle=***]";
    }
  }

  /** @param loginHandle handle sellado del login
   * @param userCode código que el alumno escribe en la página del proveedor
   * @param verificationUri página donde se escribe el código
   * @param intervalSeconds cada cuánto consultar
   * @param expiresAt vencimiento del login */
  public record DeviceStartResponse(@JsonProperty("login_handle") String loginHandle,
      @JsonProperty("user_code") String userCode,
      @JsonProperty("verification_uri") String verificationUri,
      @JsonProperty("interval_seconds") long intervalSeconds,
      @JsonProperty("expires_at") Instant expiresAt) { }

  /** @param status {@code PENDING} o {@code CONNECTED}
   * @param key la key guardada, solo en {@code CONNECTED} */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public record DevicePollResponse(String status, KeyItem key) {
    static DevicePollResponse pending() {
      return new DevicePollResponse("PENDING", null);
    }

    static DevicePollResponse connected(KeyItem key) {
      return new DevicePollResponse("CONNECTED", key);
    }
  }
}
