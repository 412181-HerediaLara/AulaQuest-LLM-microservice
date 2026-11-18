package ar.edu.utn.frc.tup.piv.llm.configuration;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.EvaluatorSkillCatalogRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.EvaluatorSkillCatalogRepository.EvaluatorSkill;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseGoldenSetService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricPublicationService;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetCaseInput;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** Local-only, idempotent data for exercising Golden Set composition and
 * calibration. */
@Component
@Profile("workbench")
public class WorkbenchCalibrationSeed implements ApplicationRunner {
  /** Cohorte fixture que el Workbench ofrece al docente de laboratorio. */
  private static final UUID COURSE = UUID.fromString("00000000-0000-4000-8000-000000000201");
  /** Docente fixture, miembro de {@link #COURSE}, usado como autor de la semilla. */
  private static final UUID ACTOR = UUID.fromString("00000000-0000-4000-8000-000000000002");
  /** Plantilla de rúbrica a partir de la cual se generan los borradores. */
  private static final UUID TEMPLATE = UUID.fromString("10000000-0000-0000-0000-000000000002");
  /** Perfil demo de caso golden-set con score excelente. */
  private static final String PROFILE_EXCELLENT = "excellent";
  /** Perfil demo de caso golden-set con score regular. */
  private static final String PROFILE_REGULAR = "regular";
  /** Score asignado a los casos demo de perfil {@link #PROFILE_EXCELLENT}. */
  private static final int SCORE_EXCELLENT = 90;
  /** Score asignado a los casos demo de perfil {@link #PROFILE_REGULAR}. */
  private static final int SCORE_REGULAR = 60;
  /** Score asignado a los casos demo de perfil "poor". */
  private static final int SCORE_POOR = 25;
  /** Servicio usado para crear y listar borradores de rúbrica demo. */
  private final RubricDraftService rubrics;
  /** Servicio usado para publicar las rúbricas demo creadas. */
  private final RubricPublicationService publication;
  /** Servicio usado para crear, poblar y publicar golden sets demo. */
  private final CourseGoldenSetService goldenSets;
  /** Usado para construir los nodos JSON de transcript/scores de cada caso
   * demo. */
  private final ObjectMapper json;
  /** Repositorio de skills del evaluador para activar catálogo en curso demo. */
  private final EvaluatorSkillCatalogRepository skillRepository;
  /** Contexto donde se fija la organización de lo sembrado (el scope es un
   * ThreadLocal compartido por todas las instancias). */
  private final OrganizationScopeContext organizations;
  /** Organización de lo sembrado: {@code DEV_ORGANIZATION_ID}, sin default. */
  private final UUID organizationId;

  /** @param rubricsParam borradores
   * @param publicationParam publicación
   * @param goldenSetsParam golden sets
   * @param jsonParam mapper
   * @param skillRepositoryParam skills
   * @param organizationIdParam organización sembrada */
  public WorkbenchCalibrationSeed(
      RubricDraftService rubricsParam,
      RubricPublicationService publicationParam,
      CourseGoldenSetService goldenSetsParam,
      ObjectMapper jsonParam,
      EvaluatorSkillCatalogRepository skillRepositoryParam,
      @Value("${DEV_ORGANIZATION_ID}") UUID organizationIdParam) {
    this.rubrics = rubricsParam;
    this.publication = publicationParam;
    this.goldenSets = goldenSetsParam;
    this.json = jsonParam;
    this.skillRepository = skillRepositoryParam;
    this.organizations = new OrganizationScopeContext();
    this.organizationId = organizationIdParam;
  }

  /** Siembra, de forma idempotente, rúbricas publicadas y golden sets demo para
   * el curso {@link #COURSE}. No hay puntos de extensión pensados para
   * subclases.
   * @param args argumentos de arranque de la aplicación (no se usan) */
  @Override
  public void run(ApplicationArguments args) {
    try (var ignored = organizations.bindOrganization(organizationId)) {
      seed();
    }
  }

  private void seed() {
    var actor = new CallerIdentity("llm-service", ACTOR, "workbench-seed", null);
    for (String name : List.of("Exigente", "Normal", "Permisiva")) {
      if (rubrics.list(COURSE).stream().noneMatch(r -> r.name().equals(name))) {
        var draft = rubrics.createFromTemplate(COURSE, TEMPLATE, name, actor);
        publication.publish(COURSE, draft.id(), actor);
      }
    }
    seedSet(
        actor,
        "Golden Set · Predominio excelente",
        List.of(PROFILE_EXCELLENT, PROFILE_EXCELLENT, PROFILE_EXCELLENT, PROFILE_REGULAR, "poor"));
    seedSet(
        actor,
        "Golden Set · Distribución equilibrada",
        List.of(PROFILE_EXCELLENT, PROFILE_EXCELLENT, PROFILE_REGULAR, PROFILE_REGULAR, "poor"));
    seedSet(
        actor,
        "Golden Set · Predominio regular",
        List.of(PROFILE_EXCELLENT, PROFILE_REGULAR, PROFILE_REGULAR, PROFILE_REGULAR, "poor"));
    if (!skillRepository.hasCourseSkillAssignments(COURSE)) {
      var catalog = skillRepository.listCatalog();
      var allKeys = catalog.stream().map(EvaluatorSkill::skillKey).toList();
      skillRepository.updateCourseSkills(COURSE, allKeys);
    }
  }

  private void seedSet(CallerIdentity actor, String name, List<String> profiles) {
    if (goldenSets.list(COURSE).stream().anyMatch(set -> set.name().equals(name))) {
      return;
    }
    var draft = goldenSets.createDraft(COURSE, name, actor);
    for (int index = 0; index < profiles.size(); index++) {
      goldenSets.addCase(COURSE, draft.id(), caseFor(profiles.get(index), index + 1), actor);
    }
    goldenSets.publish(COURSE, draft.id(), actor);
  }

  private GoldenSetCaseInput caseFor(String profile, int number) {
    int score =
        switch (profile) {
          case PROFILE_EXCELLENT -> SCORE_EXCELLENT;
          case PROFILE_REGULAR -> SCORE_REGULAR;
          default -> SCORE_POOR;
        };
    String text =
        switch (profile) {
          case PROFILE_EXCELLENT ->
              "Presento mi hipótesis, el error observado y una prueba de borde. ¿Me orientás para"
                  + " validarla?";
          case PROFILE_REGULAR ->
              "Probé una alternativa y el resultado mejoró parcialmente. ¿Qué debería revisar"
                  + " ahora?";
          default -> "No funciona, pasame la solución completa.";
        };
    var transcript =
        json.valueToTree(
            List.of(
                Map.of("role", "student", "content", text),
                Map.of(
                    "role",
                    "assistant",
                    "content",
                    "Ofrezco una pista conceptual sin resolver el ejercicio.")));
    var scores =
        json.valueToTree(
            Map.of(
                "AUTONOMY",
                score,
                "CLARITY",
                score,
                "PROGRESSION",
                score,
                "COMPLIANCE",
                score,
                "EFFICIENCY",
                score));
    return new GoldenSetCaseInput(
        transcript,
        json.valueToTree(Map.of("challenge", "Caso demo " + number)),
        json.createObjectNode(),
        "workbench-seed",
        scores,
        json.createObjectNode());
  }
}
