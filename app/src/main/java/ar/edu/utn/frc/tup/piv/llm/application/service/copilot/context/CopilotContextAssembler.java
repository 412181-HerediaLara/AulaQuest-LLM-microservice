package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.context;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibratedRubricPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EffectiveRubricConfigurationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagActiveDocumentQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillVersionPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.context.CopilotContext.MaterialFragment;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.context.CopilotContext.RubricDimensionView;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.context.CopilotContext.SkillView;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialRetrievalPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RetrievalQuery;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillAttachment;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillVersion;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillArtifact;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Arma el {@link CopilotContext} de un turno (diseno-copiloto-k1.md §7). Solo lee; no escribe ni cambia ningún
 * puerto de calibración.
 * <ul>
 *   <li>Materiales: {@link MaterialRetrievalPort} sobre todos los documentos activos de la cohorte, con el enfoque
 *       del docente como consulta léxica. Si no hay material o el RAG falla, el contexto sale con
 *       {@code materialsAvailable=false} y sin excepción.</li>
 *   <li>Rúbrica vigente: {@link CalibratedRubricPort} (versión de la calibración activa o asignada al desafío) y
 *       {@link EffectiveRubricConfigurationPort#effectiveDimensions}.</li>
 *   <li>Skills: las asociaciones activas por {@link SkillVersionPort#findAttachments}, con su versión y su
 *       artefacto. No usa {@code EvaluatorSkillRepository}.</li>
 *   <li>Enunciado: solo la clave {@code context.statement} del borrador, y solo con desafío. Ninguna otra clave
 *       del contexto se lee, así que una solución que el docente pegue en otra clave no llega al modelo.</li>
 * </ul>
 * Sin {@code @Service}: {@link MaterialRetrievalPort} no tiene bean propio (lo arma {@code RagChatService}); el
 * motor del copiloto lo cablea cuando exista. */
public class CopilotContextAssembler {

  /** Registro de la clase. */
  private static final Logger LOG = LoggerFactory.getLogger(CopilotContextAssembler.class);
  /** Clave del enunciado dentro de {@code context} del bundle v2. */
  private static final String STATEMENT_KEY = "statement";

  private final MaterialRetrievalPort retrieval;
  private final RagActiveDocumentQueryPort documents;
  private final CalibratedRubricPort calibrations;
  private final EffectiveRubricConfigurationPort rubrics;
  private final SkillVersionPort skills;
  private final CopilotContextLimits limits;

  /** @param retrievalParam recuperación de fragmentos del RAG
   * @param documentsParam documentos RAG activos de la cohorte
   * @param calibrationsParam rúbrica de la calibración vigente
   * @param rubricsParam dimensiones efectivas de una versión de rúbrica
   * @param skillsParam asociaciones y versiones de skills
   * @param limitsParam topes de texto */
  public CopilotContextAssembler(
      MaterialRetrievalPort retrievalParam,
      RagActiveDocumentQueryPort documentsParam,
      CalibratedRubricPort calibrationsParam,
      EffectiveRubricConfigurationPort rubricsParam,
      SkillVersionPort skillsParam,
      CopilotContextLimits limitsParam) {
    this.retrieval = retrievalParam;
    this.documents = documentsParam;
    this.calibrations = calibrationsParam;
    this.rubrics = rubricsParam;
    this.skills = skillsParam;
    this.limits = limitsParam;
  }

  /** Arma el contexto de un turno.
   * @param courseCohortId cohorte propietaria (clave de partición)
   * @param challengeId desafío de la sesión, o null si es de curso
   * @param teacherFocus enfoque del docente, usado como consulta del RAG; puede ser null
   * @param bundleDraft borrador actual, del que solo se lee el enunciado
   * @return el contexto, sin texto de prompt */
  public CopilotContext assemble(UUID courseCohortId, UUID challengeId, String teacherFocus, JsonNode bundleDraft) {
    Materials materials = materials(courseCohortId, teacherFocus);
    return new CopilotContext(
        courseCohortId,
        materials.fragments(),
        materials.available(),
        materials.truncated(),
        rubric(courseCohortId, challengeId),
        skills(courseCohortId, challengeId),
        statement(challengeId, bundleDraft));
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
      // Sin material el copiloto sigue; el docente lo ve en el contexto, no como error.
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
    Optional<UUID> version = calibrations.rubricVersionOf(challengeId, courseCohortId);
    if (version.isEmpty()) {
      return List.of();
    }
    return rubrics.effectiveDimensions(version.get()).stream()
        .map(dimension -> new RubricDimensionView(
            dimension.key(), dimension.label(), dimension.criterion(), dimension.weight()))
        .toList();
  }

  private List<SkillView> skills(UUID courseCohortId, UUID challengeId) {
    var views = new ArrayList<SkillView>();
    for (SkillAttachment attachment : skills.findAttachments(courseCohortId, challengeId)) {
      if (!attachment.active()) {
        continue;
      }
      UUID versionId = attachment.skillVersionId();
      Optional<SkillArtifact> artifact = skills.findArtifactByVersion(versionId);
      Optional<SkillVersion> version = skills.findVersion(versionId);
      if (artifact.isEmpty() || version.isEmpty()) {
        continue;
      }
      String key = artifact.get().skillKey();
      String name = skills.findVersionWithMetadata(versionId)
          .map(SkillVersionPort.SkillVersionWithMetadata::name)
          .orElse(null);
      String markdown = version.get().contentMarkdown();
      if (markdown.length() > limits.maxFragmentChars()) {
        markdown = markdown.substring(0, limits.maxFragmentChars());
      }
      views.add(new SkillView(key, name == null ? key : name, markdown));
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
