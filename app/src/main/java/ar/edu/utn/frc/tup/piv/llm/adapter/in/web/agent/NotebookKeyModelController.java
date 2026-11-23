package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.STUDENT_ROLE;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookKeyChoice;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookKeyResolver;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookPinnedKeys;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookPinnedKeys.Option;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** El alumno elige con qué modelo le responde el cuaderno cuando usa su key:
 * entre los que el curso fijó para el proveedor de su key. Solo el alumno
 * activo del curso, por sí mismo. */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}/agent/notebook/key/model")
public class NotebookKeyModelController {
  /** Permiso de lectura del chat del agente. */
  private static final String CONVERSATION_READ = "llm.conversation.read";
  /** Permiso de escritura del chat del agente. */
  private static final String CONVERSATION_WRITE = "llm.conversation.write";
  /** Campo del pedido. */
  static final String DEPLOYMENT_ID = "deployment_id";

  /** Quién puede abrir el cuaderno y dónde. */
  private final NotebookAccess access;
  /** Con qué key y modelo responde hoy. */
  private final NotebookKeyResolver resolver;
  /** Modelos fijados por el curso para la key del alumno. */
  private final NotebookPinnedKeys pinned;

  /** @param accessParam quién puede abrir el cuaderno y dónde
   * @param resolverParam con qué key y modelo responde hoy
   * @param pinnedParam modelos fijados por el curso para la key del alumno */
  public NotebookKeyModelController(NotebookAccess accessParam, NotebookKeyResolver resolverParam,
      NotebookPinnedKeys pinnedParam) {
    this.access = accessParam;
    this.resolver = resolverParam;
    this.pinned = pinnedParam;
  }

  /** @param courseId cohorte
   * @return los modelos que puede elegir y con cuál responde hoy */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = CONVERSATION_READ, legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE})
  @GetMapping
  public NotebookKeyModelsView models(@PathVariable UUID courseId) {
    var student = access.requireHumanStudent(courseId);
    access.requireAvailable(courseId);
    return viewOf(courseId, student);
  }

  /** @param courseId cohorte
   * @param request {@code {"deployment_id": uuid | null}}; {@code null} vuelve al de por defecto
   * @return los modelos que puede elegir y con cuál responde desde ahora */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = CONVERSATION_WRITE, legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE})
  @PutMapping
  public NotebookKeyModelsView choose(@PathVariable UUID courseId, @RequestBody ModelRequest request) {
    var student = access.requireHumanStudent(courseId);
    access.requireAvailable(courseId);
    UUID wanted = request == null ? null : request.deploymentId();
    UUID studentId = student.delegatedUserId();
    if (wanted == null) {
      pinned.clear(courseId, studentId);
      return viewOf(courseId, student);
    }
    boolean offered = !switchedOff(courseId, student) && pinned.forStudent(courseId, studentId).stream()
        .anyMatch(option -> option.deploymentId().equals(wanted));
    if (!offered) {
      throw CatalogCodes.unprocessable("El modelo no está entre los que podés elegir con tu key", DEPLOYMENT_ID,
          CatalogCodes.VALIDATION_INVALID_VALUE, Map.of("reason", "MODEL_NOT_AVAILABLE"));
    }
    pinned.choose(courseId, studentId, wanted);
    return viewOf(courseId, student);
  }

  private boolean switchedOff(UUID courseId, CallerIdentity student) {
    return NotebookKeyChoice.SWITCH_OFF.equals(resolver.resolve(courseId, student).reason());
  }

  private NotebookKeyModelsView viewOf(UUID courseId, CallerIdentity student) {
    NotebookKeyChoice choice = resolver.resolve(courseId, student);
    if (NotebookKeyChoice.SWITCH_OFF.equals(choice.reason())) {
      return new NotebookKeyModelsView(List.of(), List.of(), null, null);
    }
    List<String> providers = pinned.usable(courseId).stream().map(Option::provider).distinct().toList();
    List<ModelView> models = pinned.forStudent(courseId, student.delegatedUserId()).stream()
        .map(ModelView::of).toList();
    UUID selected = choice.use() == null ? null : choice.use().call().deploymentId();
    // Solo cuenta como elegida la preferencia que todavía se ofrece; si dejó de ser usable, rige el predeterminado.
    UUID chosen = pinned.preference(courseId, student.delegatedUserId())
        .filter(id -> models.stream().anyMatch(model -> model.deploymentId().equals(id))).orElse(null);
    return new NotebookKeyModelsView(providers, models, selected, chosen);
  }

  /** @param pinnedProviders proveedores de los modelos fijados usables del curso
   * @param models modelos que puede elegir con sus keys activas
   * @param selectedDeploymentId modelo con el que responde hoy su key, haya elección o no; {@code null} si
   *     responde la key del curso
   * @param chosenDeploymentId modelo que eligió con {@code PUT} mientras siga en {@code models}, o {@code null}
   *     para el predeterminado */
  public record NotebookKeyModelsView(
      @JsonProperty("pinned_providers") List<String> pinnedProviders,
      @JsonProperty("models") List<ModelView> models,
      @JsonProperty("selected_deployment_id") @JsonInclude(JsonInclude.Include.ALWAYS)
      UUID selectedDeploymentId,
      @JsonProperty("chosen_deployment_id") @JsonInclude(JsonInclude.Include.ALWAYS)
      UUID chosenDeploymentId) {
    /** Copia defensiva de las listas. */
    public NotebookKeyModelsView {
      pinnedProviders = List.copyOf(pinnedProviders);
      models = List.copyOf(models);
    }
  }

  /** @param deploymentId despliegue del sistema
   * @param modelId modelo del proveedor
   * @param displayName nombre del modelo para mostrar
   * @param provider nombre público del proveedor
   * @param providerLabel nombre del proveedor para mostrar */
  public record ModelView(
      @JsonProperty("deployment_id") UUID deploymentId,
      @JsonProperty("model_id") String modelId,
      @JsonProperty("display_name") String displayName,
      @JsonProperty("provider") String provider,
      @JsonProperty("provider_label") String providerLabel) {
    /** @param option modelo fijado usable
     * @return su vista */
    static ModelView of(Option option) {
      return new ModelView(option.deploymentId(), option.modelId(), option.displayName(), option.provider(),
          option.providerLabel());
    }
  }

  /** @param deploymentId modelo elegido, o {@code null} para el de por defecto */
  public record ModelRequest(@JsonProperty("deployment_id") UUID deploymentId) { }
}
