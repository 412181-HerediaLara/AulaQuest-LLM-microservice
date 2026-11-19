package ar.edu.utn.frc.tup.piv.llm.configuration;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.generator.GatewayEvaluatorAuthoringModel;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationVerdictProperties;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.GoldenSetProposalProperties;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibratedRubricPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CopilotSessionStore;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorRulesPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EffectiveRubricConfigurationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagActiveDocumentQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorSkillDirectivePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillCatalogPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillVersionPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagMetrics;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagRetrievalService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ProposedCaseScorer;
import ar.edu.utn.frc.tup.piv.llm.application.service.ProposedCaseTeamScorer;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.EvaluatorAuthoringService;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.GoldenCaseDrafter;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.cases.CopilotCaseRunner;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.cases.CopilotCaseService;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.cases.CopilotCases;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.cases.CopilotRehearsalSetup;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.turn.CopilotTurnRuntime;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.turn.CopilotTurnSettings;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotCourseRubric;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.context.CopilotContextAssembler;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.context.CopilotContextLimits;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.context.CopilotSkillCatalog;
import ar.edu.utn.frc.tup.piv.llm.application.skill.SkillContextLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillMarkdownSanitizer;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.prompt.CopilotPromptBuilder;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.prompt.CopilotPromptLimits;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.turn.CopilotTurnTask;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialRetrievalPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.LexicalSearchPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VectorStorePort;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Cableado del copiloto de calibración: contexto, prompt, parche, tarea
 * COPILOT_TURN y casos. Los topes salen de {@code llm.copilot.*}.
 *
 * <p>El modelo sale de {@link GatewayEvaluatorAuthoringModel#forFunction}
 * con la función CALIBRATION_COPILOT.
 */
@Configuration
public class CopilotTurnConfig {

  /**
   * @param historyTurns turnos previos que entran en el prompt
   * @param maxTurnChars largo máximo de cada turno previo
   * @param maxDraftChars largo máximo del borrador en el prompt
   * @return topes del prompt
   */
  @Bean
  public CopilotPromptLimits copilotPromptLimits(
      @Value("${llm.copilot.history-turns:12}") int historyTurns,
      @Value("${llm.copilot.max-turn-chars:1000}") int maxTurnChars,
      @Value("${llm.copilot.max-draft-chars:12000}") int maxDraftChars) {
    return new CopilotPromptLimits(maxDraftChars, historyTurns, maxTurnChars);
  }

  /**
   * @param maxTotalChars texto total de materiales por turno
   * @param maxFragmentChars largo de cada fragmento o skill
   * @param topK fragmentos que se piden al RAG
   * @param maxStatementChars largo del enunciado del desafío
   * @return topes del contexto
   */
  @Bean
  public CopilotContextLimits copilotContextLimits(
      @Value("${llm.copilot.context.max-total-chars:6000}") int maxTotalChars,
      @Value("${llm.copilot.context.max-fragment-chars:1200}") int maxFragmentChars,
      @Value("${llm.copilot.context.top-k:5}") int topK,
      @Value("${llm.copilot.context.max-statement-chars:4000}") int maxStatementChars) {
    return new CopilotContextLimits(maxTotalChars, maxFragmentChars, topK, maxStatementChars);
  }

  /**
   * @param limits topes del prompt
   * @return armado del prompt
   */
  @Bean
  public CopilotPromptBuilder copilotPromptBuilder(CopilotPromptLimits limits) {
    return new CopilotPromptBuilder(limits);
  }

  // RagChatService arma su retrieval por dentro: acá va el único bean del
  // puerto. El copiloto usa solo el camino léxico (sin vector).
  /**
   * @param vectorStore almacén vectorial (camino denso, no usado)
   * @param lexicalSearch búsqueda léxica del modo sin IA
   * @param supportPolicies política de respaldo vigente
   * @param metrics métricas de recuperación
   * @return recuperación de fragmentos del RAG
   */
  @Bean
  public MaterialRetrievalPort copilotMaterialRetrieval(
      VectorStorePort vectorStore,
      LexicalSearchPort lexicalSearch,
      SupportPolicyPort supportPolicies,
      RagMetrics metrics) {
    return new RagRetrievalService(vectorStore, lexicalSearch, supportPolicies, metrics);
  }

  // Catálogo de skills del docente y reglas con que se validan sus skills.
  @Bean
  static CopilotSkillCatalog copilotSkillCatalog(
      SkillCatalogPort catalog,
      EvaluatorSkillDirectivePort directives,
      SkillMarkdownSanitizer sanitizer,
      SkillContextLimits skillLimits) {
    return new CopilotSkillCatalog(catalog, directives, sanitizer, skillLimits);
  }

  // Ensamblador del contexto de cada turno: materiales, rúbrica, skills que
  // rigen y catálogo de skills.
  @Bean
  static CopilotContextAssembler copilotContextAssembler(
      MaterialRetrievalPort retrieval,
      RagActiveDocumentQueryPort documents,
      CalibratedRubricPort calibrations,
      EffectiveRubricConfigurationPort rubrics,
      CopilotSkillCatalog skillCatalog,
      CopilotContextLimits limits) {
    return new CopilotContextAssembler(retrieval, documents, calibrations, rubrics, skillCatalog, limits);
  }

  // Serializador, reloj y rúbrica heredable que usa la tarea del turno.
  @Bean
  static CopilotTurnRuntime copilotTurnRuntime(ObjectMapper mapper, Clock clock, CopilotCourseRubric courseRubric) {
    return new CopilotTurnRuntime(mapper, clock, courseRubric);
  }

  // Tarea COPILOT_TURN de la cola; el modelo es la función CALIBRATION_COPILOT.
  @Bean
  static CopilotTurnTask copilotTurnTask(
      GatewayEvaluatorAuthoringModel generator,
      CopilotSessionStore store,
      CopilotContextAssembler assembler,
      CopilotTurnSettings settings,
      CopilotTurnRuntime runtime,
      CopilotCases cases) {
    return new CopilotTurnTask(generator.forFunction(ModelFunction.CALIBRATION_COPILOT), store, assembler, settings,
        runtime, cases);
  }

  /**
   * @param limits topes del prompt
   * @param maxOutputTokens tope de salida por llamada
   * @return ajustes de la tarea del turno
   */
  @Bean
  public CopilotTurnSettings copilotTurnSettings(
      CopilotPromptLimits limits,
      @Value("${llm.calibration-copilot.max-output-tokens:2000}") int maxOutputTokens) {
    return new CopilotTurnSettings(limits, maxOutputTokens);
  }

  /**
   * @param caseRunner ejecutor de los turnos de generación y ensayo
   * @param caseService encolador de la generación de casos
   * @return las piezas de casos
   */
  @Bean
  public CopilotCases copilotCases(CopilotCaseRunner caseRunner, CopilotCaseService caseService) {
    return new CopilotCases(caseRunner, caseService);
  }

  /** @param generator modelo del copiloto
   * @param scorer ensayo del curso
   * @param mapper serializador JSON
   * @param proposal regeneraciones por caso
   * @param verdict tolerancias del veredicto D
   * @return el generador de casos, el del golden set asistido con otro modelo */
  @Bean
  public GoldenCaseDrafter copilotCaseDrafter(
      GatewayEvaluatorAuthoringModel generator,
      ProposedCaseScorer scorer,
      ObjectMapper mapper,
      GoldenSetProposalProperties proposal,
      CalibrationVerdictProperties verdict) {
    return new GoldenCaseDrafter(generator.forFunction(ModelFunction.CALIBRATION_COPILOT), scorer, mapper,
        new GoldenCaseDrafter.Options(proposal.maxRegenerations(), verdict.maxCaseFinalError(),
            verdict.maxDimensionError(), proposal.rehearsalRepetitions(), proposal.targetMode()));
  }

  /** @param drafter generador de casos del copiloto
   * @param scorer ensayo con el equipo del curso
   * @param setup skills y reglas del docente del ensayo
   * @param store sesiones y turnos
   * @param mapper serializador JSON
   * @param clock reloj del sistema
   * @return el ejecutor de casos */
  @Bean
  public CopilotCaseRunner copilotCaseRunner(
      GoldenCaseDrafter drafter,
      ProposedCaseTeamScorer scorer,
      CopilotRehearsalSetup setup,
      CopilotSessionStore store,
      ObjectMapper mapper,
      Clock clock) {
    return new CopilotCaseRunner(drafter, scorer, setup, store, mapper, clock);
  }

  /** @param skillCatalog skills que rigen al curso o al desafío
   * @param versions versiones de skills del catálogo
   * @param sanitizer sanitizador del alta de skills
   * @param rules reglas del docente
   * @return skills y reglas que ve el ensayo del equipo */
  @Bean
  public CopilotRehearsalSetup copilotRehearsalSetup(
      CopilotSkillCatalog skillCatalog,
      SkillVersionPort versions,
      SkillMarkdownSanitizer sanitizer,
      CourseEvaluatorRulesPort rules) {
    return new CopilotRehearsalSetup(skillCatalog, versions, sanitizer, rules);
  }

  /**
   * @param store sesiones y turnos
   * @param queue cola de autoría que encola los trabajos COPILOT_TURN
   * @param mapper serializador JSON
   * @param clock reloj del sistema
   * @return el caso de uso de casos
   */
  @Bean
  public CopilotCaseService copilotCaseService(
      CopilotSessionStore store,
      EvaluatorAuthoringService queue,
      ObjectMapper mapper,
      Clock clock) {
    return new CopilotCaseService(store, queue, mapper, clock);
  }
}
