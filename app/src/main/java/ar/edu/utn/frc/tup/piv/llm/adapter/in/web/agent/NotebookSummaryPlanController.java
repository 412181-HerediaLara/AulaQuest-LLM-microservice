package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.STUDENT_ROLE;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.SummaryPlanService;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.SummaryPlan;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Plan de un resumen del cuaderno (SDD 22, F13): el alumno lo ve en el panel y
 * retoca a mano el del último resumen (reordenar, renombrar, quitar), sin
 * gastar. Lo de contenido se pide en el chat. Solo el alumno activo del curso y
 * solo sus resúmenes. */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}/agent/notebook/messages/{messageId}/summary-plan")
public class NotebookSummaryPlanController {
  /** Permiso de lectura del chat del agente. */
  private static final String READ = "llm.conversation.read";
  /** Permiso de escritura del chat del agente. */
  private static final String WRITE = "llm.conversation.write";
  /** Largo máximo del id de una sección. */
  private static final int MAX_SECTION_ID_CHARS = 40;

  /** Quién puede abrir el cuaderno y dónde. */
  private final NotebookAccess access;
  /** Planes de los resúmenes. */
  private final SummaryPlanService plans;

  /** @param accessParam quién puede abrir el cuaderno y dónde
   * @param plansParam planes de los resúmenes */
  public NotebookSummaryPlanController(NotebookAccess accessParam, SummaryPlanService plansParam) {
    this.access = accessParam;
    this.plans = plansParam;
  }

  /** @param courseId cohorte
   * @param messageId resumen
   * @return su plan; 404 si no es un resumen del alumno o no tiene plan */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = READ, legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE})
  @GetMapping
  public SummaryPlanView get(@PathVariable UUID courseId, @PathVariable UUID messageId) {
    CallerIdentity student = access.requireHumanStudent(courseId);
    access.requireAvailable(courseId);
    return SummaryPlanView.of(plans.get(courseId, student, messageId));
  }

  /** @param courseId cohorte
   * @param messageId resumen, el último de su conversación
   * @param input plan retocado y la versión que leyó el alumno
   * @return el plan guardado */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = WRITE, legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE})
  @PutMapping
  public SummaryPlanView update(@PathVariable UUID courseId, @PathVariable UUID messageId,
      @Valid @RequestBody PlanInput input) {
    CallerIdentity student = access.requireHumanStudent(courseId);
    access.requireAvailable(courseId);
    return SummaryPlanView.of(plans.update(courseId, student, messageId, input.toPlan(), input.version()));
  }

  // Plan que manda el alumno.
  // - title: título
  // - goal: objetivo, opcional
  // - level: basic, intermediate o advanced
  // - sections: secciones, en orden
  // - emphasis: en qué enfocarse
  // - exclude: qué dejar afuera
  // - version: versión que leyó
  public record PlanInput(
      @NotNull @Size(min = SummaryPlan.MIN_TITLE_CHARS, max = SummaryPlan.MAX_TITLE_CHARS) String title,
      @Size(max = SummaryPlan.MAX_TEXT_CHARS) String goal,
      String level,
      @NotNull @Size(min = 1, max = SummaryPlan.MAX_SECTIONS) List<@Valid @NotNull SectionInput> sections,
      @Size(max = SummaryPlan.MAX_ITEMS) List<@Size(max = SummaryPlan.MAX_ITEM_CHARS) String> emphasis,
      @Size(max = SummaryPlan.MAX_ITEMS) List<@Size(max = SummaryPlan.MAX_ITEM_CHARS) String> exclude,
      @NotNull @Positive Integer version) {

    SummaryPlan toPlan() {
      var parsedLevel = level == null ? SummaryPlan.Level.INTERMEDIATE
          : SummaryPlan.Level.of(level).orElseThrow(() -> outOfCatalog("level"));
      List<SummaryPlan.Section> parsed = sections.stream().map(SectionInput::toSection).toList();
      try {
        return new SummaryPlan(title, goal, parsedLevel, parsed, emphasis, exclude);
      } catch (IllegalArgumentException invalid) {
        throw invalidField("El plan no es válido", "title", invalid);
      }
    }
  }

  /** Una sección que manda el alumno.
   * @param id id que recibió, o nulo si es nueva
   * @param title título
   * @param focus qué explica, opcional
   * @param depth brief, normal o deep
   * @param examples si lleva ejemplos */
  public record SectionInput(
      @Size(max = MAX_SECTION_ID_CHARS) String id,
      @NotNull @Size(min = 1, max = SummaryPlan.MAX_TITLE_CHARS) String title,
      @Size(max = SummaryPlan.MAX_TEXT_CHARS) String focus,
      String depth,
      Boolean examples) {

    SummaryPlan.Section toSection() {
      var parsedDepth = depth == null ? SummaryPlan.Depth.NORMAL
          : SummaryPlan.Depth.of(depth).orElseThrow(() -> outOfCatalog("sections.depth"));
      try {
        return new SummaryPlan.Section(id, title, focus, parsedDepth, Boolean.TRUE.equals(examples), false);
      } catch (IllegalArgumentException invalid) {
        throw invalidField("La sección no es válida", "sections.title", invalid);
      }
    }
  }

  // Lo mismo que CatalogCodes.invalid, conservando por qué no se pudo armar.
  private static CodedException invalidField(String detail, String field, IllegalArgumentException cause) {
    return new CodedException(CatalogCodes.VALIDATION_ERROR, detail, Map.of(),
        List.of(CatalogCodes.fieldError(field, CatalogCodes.VALIDATION_OUT_OF_RANGE, Map.of())), cause);
  }

  private static RuntimeException outOfCatalog(String field) {
    return CatalogCodes.invalid("Opción fuera del catálogo", field, CatalogCodes.VALIDATION_OUT_OF_RANGE,
        Map.of());
  }
}
