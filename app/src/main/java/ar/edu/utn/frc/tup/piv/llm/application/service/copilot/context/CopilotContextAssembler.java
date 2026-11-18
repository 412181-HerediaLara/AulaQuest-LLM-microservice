package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.context;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibratedRubricPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EffectiveRubricConfigurationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagActiveDocumentQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.model.EvaluatorSkillDirective;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.context.CopilotContext.CatalogSkill;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.context.CopilotContext.MaterialFragment;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.context.CopilotContext.RubricDimensionView;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.context.CopilotContext.SkillView;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotSkillRules;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialRetrievalPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RetrievalQuery;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Arma el contexto de un turno (diseño K1 §7). Solo lee: materiales del RAG,
 * rúbrica vigente, skills que rigen (las mismas que ve el evaluador), catálogo
 * de skills visible para el docente y enunciado (solo con desafío, sin
 * solución).
 * Sin {@code @Service}: el motor del copiloto lo cablea.
 */
public class CopilotContextAssembler {

  /** Registro de la clase. */
  private static final Logger LOG = LoggerFactory.getLogger(CopilotContextAssembler.class);
  /** Clave del enunciado dentro de {@code context} del bundle v2. */
  private static final String STATEMENT_KEY = "statement";
  /** Largo máximo de la descripción de una skill del catálogo en el prompt. */
  private static final int MAX_CATALOG_DESCRIPTION = 200;
  /** Caracteres fijos de cada línea del catálogo (viñeta y separadores). */
  private static final int CATALOG_LINE_OVERHEAD = 12;

  /** Recuperación de fragmentos del RAG. */
  private final MaterialRetrievalPort retrieval;
  /** Documentos RAG activos de la cohorte. */
  private final RagActiveDocumentQueryPort documents;
  /** Calibraciones activas del curso. */
  private final CalibratedRubricPort calibrations;
  /** Configuración efectiva de la rúbrica. */
  private final EffectiveRubricConfigurationPort rubrics;
  /** Skills que rigen y catálogo de skills visible para el docente. */
  private final CopilotSkillCatalog skillCatalog;
  /** Topes del contexto. */
  private final CopilotContextLimits limits;

  /**
   * @param retrievalParam recuperación de fragmentos del RAG
   * @param documentsParam documentos RAG activos de la cohorte
   * @param calibrationsParam rúbrica de la calibración vigente
   * @param rubricsParam dimensiones efectivas de una versión de rúbrica
   * @param skillCatalogParam skills que rigen y catálogo del docente
   * @param limitsParam topes de texto
   */
  public CopilotContextAssembler(
      MaterialRetrievalPort retrievalParam,
      RagActiveDocumentQueryPort documentsParam,
      CalibratedRubricPort calibrationsParam,
      EffectiveRubricConfigurationPort rubricsParam,
      CopilotSkillCatalog skillCatalogParam,
      CopilotContextLimits limitsParam) {
    this.retrieval = retrievalParam;
    this.documents = documentsParam;
    this.calibrations = calibrationsParam;
    this.rubrics = rubricsParam;
    this.skillCatalog = skillCatalogParam;
    this.limits = limitsParam;
  }

  /**
   * Arma el contexto de un turno.
   * @param courseCohortId cohorte propietaria (clave de partición)
   * @param challengeId desafío de la sesión, o null si es de curso
   * @param teacherFocus enfoque del docente, consulta del RAG; puede ser null
   * @param bundleDraft borrador; de él solo se lee el enunciado
   * @return el contexto, sin catálogo de skills ni texto de prompt
   */
  public CopilotContext assemble(UUID courseCohortId, UUID challengeId, String teacherFocus, JsonNode bundleDraft) {
    return assemble(courseCohortId, challengeId, null, teacherFocus, bundleDraft);
  }

  /**
   * @param courseCohortId cohorte propietaria (clave de partición)
   * @param challengeId desafío de la sesión, o null si es de curso
   * @param teacherUserId docente delegado del turno; null deja el catálogo vacío
   * @param teacherFocus enfoque del docente, consulta del RAG; puede ser null
   * @param bundleDraft borrador; de él solo se lee el enunciado
   * @return el contexto, sin texto de prompt
   */
  public CopilotContext assemble(UUID courseCohortId, UUID challengeId, UUID teacherUserId, String teacherFocus,
      JsonNode bundleDraft) {
    Materials materials = materials(courseCohortId, teacherFocus);
    Catalog catalog = catalog(teacherUserId);
    return new CopilotContext(
        courseCohortId,
        materials.fragments(),
        materials.available(),
        materials.truncated(),
        rubric(courseCohortId, challengeId),
        skills(courseCohortId, challengeId),
        statement(challengeId, bundleDraft),
        catalog.entries(),
        catalog.truncated());
  }

  private record Catalog(List<CatalogSkill> entries, boolean truncated) {
    static Catalog none() {
      return new Catalog(List.of(), false);
    }
  }

  // Catálogo del docente con tope de entradas y de caracteres. Sin docente o
  // si no se puede leer, el turno sigue sin catálogo.
  private Catalog catalog(UUID teacherUserId) {
    if (teacherUserId == null) {
      return Catalog.none();
    }
    try {
      List<CatalogSkill> all = skillCatalog.visibleTo(teacherUserId);
      var kept = new ArrayList<CatalogSkill>();
      int remaining = limits.maxCatalogChars();
      for (CatalogSkill skill : all) {
        CatalogSkill shown = shortened(skill);
        int size = lineChars(shown);
        if (kept.size() >= limits.maxCatalogEntries() || size > remaining) {
          return new Catalog(kept, true);
        }
        kept.add(shown);
        remaining -= size;
      }
      return new Catalog(kept, false);
    } catch (RuntimeException failure) {
      LOG.warn("Catálogo de skills del copiloto no disponible: {}", failure.getClass().getSimpleName());
      return Catalog.none();
    }
  }

  private CatalogSkill shortened(CatalogSkill skill) {
    String description = skill.description();
    if (description != null && description.length() > MAX_CATALOG_DESCRIPTION) {
      description = description.substring(0, MAX_CATALOG_DESCRIPTION);
    }
    return new CatalogSkill(skill.key(), skill.name(), description, skill.tags());
  }

  private static int lineChars(CatalogSkill skill) {
    int tags = skill.tags().stream().mapToInt(String::length).sum();
    return skill.key().length() + (skill.name() == null ? 0 : skill.name().length())
        + (skill.description() == null ? 0 : skill.description().length()) + tags + CATALOG_LINE_OVERHEAD;
  }

  /**
   * Reglas con que se validan las skills de un parche del turno: las claves
   * del catálogo completo del docente (no solo las que entran en el prompt) y
   * el control del texto de una skill en línea.
   * @param teacherUserId docente delegado del turno
   * @return las reglas
   */
  public CopilotSkillRules skillRules(UUID teacherUserId) {
    return skillCatalog.rulesFor(teacherUserId);
  }

  private record Materials(List<MaterialFragment> fragments, boolean available, boolean truncated) {
    static Materials none() {
      return new Materials(List.of(), false, false);
    }
  }

  private Materials materials(UUID courseCohortId, String teacherFocus) {
    try {
      List<UUID> documentIds = documents.findActiveByCourse(courseCohortId).stream()
          .map(RagDocument::id)
          .toList();
      if (documentIds.isEmpty()) {
        return Materials.none();
      }
      if (teacherFocus == null || teacherFocus.isBlank()) {
        return new Materials(List.of(), true, false);
      }
      List<DocumentChunk> chunks = retrieval
          .retrieve(courseCohortId, documentIds, new RetrievalQuery(teacherFocus, null, limits.topK()))
          .chunks();
      return excerpts(chunks == null ? List.of() : chunks);
    } catch (RuntimeException failure) {
      // Sin material el copiloto sigue; el docente lo ve en el contexto, no
      // como error.
      LOG.warn("Materiales del copiloto no disponibles: {}", failure.getClass().getSimpleName());
      return Materials.none();
    }
  }

  private Materials excerpts(List<DocumentChunk> chunks) {
    var fragments = new ArrayList<MaterialFragment>();
    int remaining = limits.maxTotalChars();
    boolean truncated = false;
    for (DocumentChunk chunk : chunks) {
      String text = chunk.content() == null ? null : chunk.content().text();
      if (text == null || text.isBlank()) {
        continue;
      }
      if (remaining == 0) {
        truncated = true;
        break;
      }
      String excerpt = text.strip();
      int cap = Math.min(limits.maxFragmentChars(), remaining);
      if (excerpt.length() > cap) {
        excerpt = excerpt.substring(0, cap);
        truncated = true;
      }
      remaining -= excerpt.length();
      String documentName = chunk.location() == null ? null : chunk.location().documentName();
      fragments.add(new MaterialFragment(documentName, excerpt));
    }
    return new Materials(fragments, true, truncated);
  }

  private List<RubricDimensionView> rubric(UUID courseCohortId, UUID challengeId) {
    Optional<UUID> version = calibrations.governingOf(challengeId, courseCohortId)
        .map(CalibratedRubricPort.GoverningCalibration::rubricVersionId);
    if (version.isEmpty()) {
      return List.of();
    }
    return rubrics.effectiveDimensions(version.get()).stream()
        .map(dimension -> new RubricDimensionView(
            dimension.key(), dimension.label(), dimension.criterion(), dimension.weight()))
        .toList();
  }

  // Las skills que rigen, igual que el evaluador: la foto de la calibración
  // vigente (del desafío o del curso) y, sin foto, los adjuntos del curso.
  private List<SkillView> skills(UUID courseCohortId, UUID challengeId) {
    List<EvaluatorSkillDirective> governing = skillCatalog.governing(courseCohortId, challengeId);
    var views = new ArrayList<SkillView>();
    for (EvaluatorSkillDirective directive : governing) {
      String markdown = directive.systemInstruction() == null ? "" : directive.systemInstruction();
      if (markdown.length() > limits.maxFragmentChars()) {
        markdown = markdown.substring(0, limits.maxFragmentChars());
      }
      String name = directive.name() == null ? directive.skillKey() : directive.name();
      views.add(new SkillView(directive.skillKey(), name, markdown));
    }
    return views;
  }

  private String statement(UUID challengeId, JsonNode bundleDraft) {
    if (challengeId == null || bundleDraft == null) {
      return null;
    }
    JsonNode context = bundleDraft.get("context");
    JsonNode statement = context == null ? null : context.get(STATEMENT_KEY);
    if (statement == null || !statement.isTextual() || statement.asText().isBlank()) {
      return null;
    }
    String text = statement.asText().strip();
    return text.length() > limits.maxStatementChars() ? text.substring(0, limits.maxStatementChars()) : text;
  }
}
