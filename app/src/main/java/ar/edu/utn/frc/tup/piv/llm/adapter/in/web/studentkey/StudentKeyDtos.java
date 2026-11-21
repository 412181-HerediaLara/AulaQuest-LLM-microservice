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
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.ByokProviderId;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.RetentionClass;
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
  /** Nombre JSON del nombre del proveedor para mostrar. */
  static final String PROVIDER_LABEL = "provider_label";
  /** Nombre JSON de la clase de retención. */
  static final String RETENTION_CLASS = "retention_class";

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

  // Proveedor que el alumno puede cargar.
  // - provider: identificador público y estable
  // - label: nombre para mostrar
  // - providerLabel: igual que label, con el nombre de los demás objetos
  // - retentionClass: retención del proveedor (la menos favorable)
  // - keyPrefix: prefijo de la key si su formato se valida; si no, ausente
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public record AdmittedProvider(String provider, String label, @JsonProperty(PROVIDER_LABEL) String providerLabel,
      @JsonProperty(RETENTION_CLASS) String retentionClass, @JsonProperty("key_prefix") String keyPrefix) {
    static AdmittedProvider from(StudentKeyProvider source) {
      return new AdmittedProvider(source.id(), source.label(), source.label(), source.retention().name(),
          source.keyPrefix().isEmpty() ? null : source.keyPrefix());
    }
  }

  // Una key del alumno: lleva la máscara, nunca la key.
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record KeyItem(String provider, @JsonProperty(PROVIDER_LABEL) String providerLabel, boolean offered,
      @JsonProperty("masked_key") String maskedKey, String status, int priority,
      @JsonProperty("last_failure_reason") String lastFailureReason,
      @JsonProperty("last_failure_at") Instant lastFailureAt,
      @JsonProperty(CONSENT_VERSION) String consentVersion, @JsonProperty("created_at") Instant createdAt,
      @JsonProperty("rotated_at") Instant rotatedAt, @JsonProperty("last_used_at") Instant lastUsedAt) {
    /** Key recién guardada: el nombre del proveedor es su identificador.
     * @param key key guardada
     * @return la key, con su proveedor ofrecido */
    static KeyItem from(StoredKey key) {
      return from(key, Map.of(key.provider(), key.provider()));
    }

    static KeyItem from(StoredKey key, Map<String, String> offered) {
      return new KeyItem(key.provider(), offered.getOrDefault(key.provider(), key.provider()),
          offered.containsKey(key.provider()), key.mask(), key.status(), key.priority(), key.lastFailureReason(),
          key.lastFailureAt(),
          key.consentVersion(), key.createdAt(), key.rotatedAt(), key.lastUsedAt());
    }
  }

  /** @param admittedProviders proveedores admitidos
   * @param consentVersion consentimiento vigente
   * @param keys keys del alumno
   * @param studentKeysEnabled si la organización dejó usar las keys de alumnos */
  public record KeyOverview(@JsonProperty("admitted_providers") List<AdmittedProvider> admittedProviders,
      @JsonProperty(CONSENT_VERSION) String consentVersion, List<KeyItem> keys,
      @JsonProperty("student_keys_enabled") boolean studentKeysEnabled) {
    static KeyOverview from(Overview overview) {
      Map<String, String> offered = new java.util.HashMap<>();
      overview.admitted().forEach(provider -> offered.put(provider.id(), provider.label()));
      return new KeyOverview(overview.admitted().stream().map(AdmittedProvider::from).toList(),
          overview.consentVersion(), overview.keys().stream().map(key -> KeyItem.from(key, offered)).toList(),
          overview.studentKeysEnabled());
    }
  }

  /** @param ok si el proveedor aceptó la key
   * @param latencyMs latencia del proveedor */
  public record TestResult(boolean ok, @JsonProperty("latency_ms") long latencyMs) { }

  // Un modelo fijado o disponible.
  // - provider: identificador público del proveedor
  // - function: tutor o code_agent
  // - deploymentId: despliegue del sistema
  // - modelId: modelo
  // - displayName: nombre para mostrar, solo en los disponibles
  // - valid: solo en los fijados, si el modelo sigue habilitado
  // - providerLabel: nombre del proveedor, solo en los disponibles
  // - retentionClass: retención declarada por el ADMIN (disponibles)
  // - acceptedForAssistedLevels: aceptación del ADMIN (disponibles)
  // - assistedAllowed: si atiende ASISTIDO y AGENTE con la key del alumno
  //   (disponibles)
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public record ModelItem(String provider, String function, @JsonProperty(DEPLOYMENT_ID) UUID deploymentId,
      @JsonProperty("model_id") String modelId, @JsonProperty("display_name") String displayName,
      Boolean valid, @JsonProperty(PROVIDER_LABEL) String providerLabel,
      @JsonProperty(RETENTION_CLASS) String retentionClass,
      @JsonProperty("accepted_for_assisted_levels") Boolean acceptedForAssistedLevels,
      @JsonProperty("assisted_allowed") Boolean assistedAllowed) {
    static ModelItem from(PinnedView view) {
      var pin = view.pin();
      return new ModelItem(pin.provider(), pin.function(), pin.deploymentId(), pin.modelId(), null, view.valid(),
          null, null, null, null);
    }

    static ModelItem from(FunctionModel model) {
      return new ModelItem(model.provider(), model.function(), model.deploymentId(), model.modelId(),
          model.displayName(), null, model.providerLabel(), model.retentionClass().name(),
          model.acceptedForAssistedLevels(), model.assistedAllowed());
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

  // Marca BYOK de un modelo, tal como la manda el ADMIN. Lo que no viene
  // conserva el valor actual.
  // - deploymentId: despliegue del sistema
  // - tutorEnabled: habilitado para el tutor
  // - codeAgentEnabled: habilitado para Ask y Agent
  // - retentionClass: retención del proveedor (o la derivada del host)
  // - acceptedForAssistedLevels: aceptación del ADMIN para ASISTIDO y AGENTE
  // - probeMode: MODELS o CHAT_1_TOKEN
  public record ByokMarkRequest(@JsonProperty(DEPLOYMENT_ID) UUID deploymentId,
      @JsonProperty("tutor_enabled") boolean tutorEnabled,
      @JsonProperty("code_agent_enabled") boolean codeAgentEnabled,
      @JsonProperty(RETENTION_CLASS) String retentionClass,
      @JsonProperty("accepted_for_assisted_levels") Boolean acceptedForAssistedLevels,
      @JsonProperty("probe_mode") String probeMode) {
    Mark toMark() {
      return new Mark(deploymentId, tutorEnabled, codeAgentEnabled, retention(), acceptedForAssistedLevels,
          probeMode);
    }

    private RetentionClass retention() {
      if (retentionClass == null || retentionClass.isBlank()) {
        return null;
      }
      return RetentionClass.find(retentionClass).orElseThrow(() -> CatalogCodes.unprocessable(
          "retention_class no es una clase conocida.", RETENTION_CLASS, CatalogCodes.VALIDATION_INVALID_VALUE,
          Map.of()));
    }
  }

  /** @param models marcas a dejar; los modelos que no vienen quedan sin marca */
  public record ByokModelsRequest(List<ByokMarkRequest> models) { }

  /** Alta de un modelo del catálogo BYOK.
   * @param provider Codex o un proveedor del catálogo
   * @param modelId modelo en el proveedor
   * @param acceptRetention acepta la retención del host */
  public record CatalogModelRequest(String provider, @JsonProperty("model_id") String modelId,
      @JsonProperty("accept_retention") Boolean acceptRetention) { }

  // Un modelo del sistema con sus marcas BYOK.
  // - deploymentId: despliegue del sistema
  // - provider: identificador público del proveedor
  // - modelId: modelo
  // - displayName: nombre para mostrar
  // - tutorEnabled: habilitado para el tutor
  // - codeAgentEnabled: habilitado para Ask y Agent
  // - providerLabel: nombre del proveedor para mostrar
  // - host: host al que sale la key del alumno
  // - retentionClass: cómo retiene el proveedor lo que recibe
  // - acceptedForAssistedLevels: el ADMIN lo aceptó para ASISTIDO y AGENTE
  // - acceptedBy: ADMIN que lo aceptó
  // - acceptedAt: cuándo lo aceptó
  // - probeMode: cómo se prueba la key del alumno
  public record ByokModelItem(@JsonProperty(DEPLOYMENT_ID) UUID deploymentId, String provider,
      @JsonProperty("model_id") String modelId, @JsonProperty("display_name") String displayName,
      @JsonProperty("tutor_enabled") boolean tutorEnabled,
      @JsonProperty("code_agent_enabled") boolean codeAgentEnabled,
      @JsonProperty(PROVIDER_LABEL) String providerLabel, String host,
      @JsonProperty(RETENTION_CLASS) String retentionClass,
      @JsonProperty("accepted_for_assisted_levels") boolean acceptedForAssistedLevels,
      @JsonProperty("accepted_by") UUID acceptedBy, @JsonProperty("accepted_at") Instant acceptedAt,
      @JsonProperty("probe_mode") String probeMode) {
    static ByokModelItem from(ByokModel model) {
      var policy = model.policy();
      return new ByokModelItem(model.deploymentId(), model.provider(), model.modelId(), model.displayName(),
          false, model.codeAgentEnabled(), model.origin().providerLabel(), hostOf(model),
          policy.retentionClass().name(), policy.acceptedForAssistedLevels(), policy.acceptedBy(),
          policy.acceptedAt(), policy.probeMode());
    }

    private static String hostOf(ByokModel model) {
      String fromUrl = ByokProviderId.host(model.origin().baseUrl());
      return fromUrl != null ? fromUrl : switch (model.origin().providerKey()) {
        case ByokProviderId.GEMINI -> "generativelanguage.googleapis.com";
        case ByokProviderId.ANTHROPIC -> "api.anthropic.com";
        case ByokProviderId.CHATGPT_CODEX -> "chatgpt.com";
        default -> null;
      };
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
      List<EffectiveItem> effective, @JsonProperty("organization_enabled") boolean organizationEnabled,
      @JsonProperty("organization_locked_reason")
      @JsonInclude(JsonInclude.Include.ALWAYS) String organizationLockedReason) {
    static PolicyResponse from(PolicyView view) {
      var policy = view.policy();
      return new PolicyResponse(view.courseId(), view.configured(), view.practiceMode(), "SYSTEM_ONLY",
          view.pinned().stream().map(ModelItem::from).toList(),
          view.enabled().stream().map(ModelItem::from).toList(), view.admittedProviders(),
          policy == null ? null : policy.updatedAt(), policy == null ? null : policy.updatedBy(),
          view.effective().stream().map(EffectiveItem::from).toList(), view.organizationEnabled(),
          view.organizationLockedReason());
    }
  }

  /** @param assistance nivel de asistencia
   * @param function función que lo sirve
   * @param available si responde
   * @param reason por qué no responde; {@code null} si responde
   * @param byokApplicable si la función admite la key del alumno (falso
   *     con la función apagada, sin moderador o en TEACHER_KEY_ONLY) */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record EffectiveItem(String assistance, String function, boolean available, String reason,
      @JsonProperty("byok_applicable") boolean byokApplicable) {
    static EffectiveItem from(LevelState level) {
      return new EffectiveItem(level.assistance(), level.function(), level.available(), level.reason(),
          level.byokApplicable());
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

  // Modo de práctica de un curso para Practical.
  // - courseId: curso
  // - practiceMode: modo que rige hoy (SYSTEM_ONLY si ningún nivel admite
  //   la key del alumno); es el que Practical congela en el intento
  // - configuredPracticeMode: modo que fijó el docente
  // - levels: si cada nivel admite la key del alumno y, si no, por qué
  public record ModeResponse(@JsonProperty(COURSE_ID) UUID courseId,
      @JsonProperty(PRACTICE_MODE) String practiceMode,
      @JsonProperty("configured_practice_mode") String configuredPracticeMode, List<ModeLevelItem> levels) {
  }

  // - assistance: nivel de asistencia
  // - function: función que lo sirve
  // - byokApplicable: si la función admite la key del alumno
  // - reason: FUNCTION_DISABLED, FUNCTION_TEACHER_KEY_ONLY o
  //   MODERATOR_UNAVAILABLE si no la admite; null si la admite
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record ModeLevelItem(String assistance, String function,
      @JsonProperty("byok_applicable") boolean byokApplicable, String reason) { }

  /** @param offeredProviders proveedores que admite al menos uno de los cursos
   * @param courses cursos del alumno en la organización */
  public record CourseViewResponse(@JsonProperty("offered_providers") List<String> offeredProviders,
      List<CourseItem> courses) {
    static CourseViewResponse from(View view) {
      return new CourseViewResponse(view.offeredProviders(), view.courses().stream().map(CourseItem::from).toList());
    }
  }

  // Un curso del alumno.
  // - courseId: curso
  // - practiceMode: modo que rige; SYSTEM_ONLY si ningún nivel admite la
  //   key del alumno
  // - configuredPracticeMode: modo que fijó el docente
  // - byokAvailable: si algún nivel admite la key del alumno
  // - admittedProviders: proveedores que el curso admite (vacío si no
  //   hay key propia posible)
  // - levels: los tres niveles
  public record CourseItem(@JsonProperty(COURSE_ID) UUID courseId, @JsonProperty(PRACTICE_MODE) String practiceMode,
      @JsonProperty("configured_practice_mode") String configuredPracticeMode,
      @JsonProperty("byok_available") boolean byokAvailable,
      @JsonProperty("admitted_providers") List<String> admittedProviders, List<CourseLevelItem> levels) {
    static CourseItem from(CourseView course) {
      return new CourseItem(course.courseId(), course.practiceMode(), course.configuredPracticeMode(),
          course.byokAvailable(), course.admittedProviders(),
          course.levels().stream().map(CourseLevelItem::from).toList());
    }
  }

  /** @param assistance nivel
   * @param source fuente del próximo turno
   * @param provider proveedor de la key que se usaría, o null
   * @param skippedKeys keys saltadas y por qué
   * @param unavailableReason por qué la función no responde, o null
   * @param byokApplicable si la función admite la key del alumno */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record CourseLevelItem(String assistance, String source, String provider,
      @JsonProperty("skipped_keys") List<SkippedKeyItem> skippedKeys,
      @JsonProperty("unavailable_reason") String unavailableReason,
      @JsonProperty("byok_applicable") boolean byokApplicable) {
    static CourseLevelItem from(LevelView level) {
      return new CourseLevelItem(level.assistance(), level.source().name(), level.provider(),
          level.skippedKeys().stream().map(SkippedKeyItem::from).toList(), level.unavailableReason(),
          level.byokApplicable());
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
