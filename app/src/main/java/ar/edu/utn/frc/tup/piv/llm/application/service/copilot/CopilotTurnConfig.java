package ar.edu.utn.frc.tup.piv.llm.application.service.copilot;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.generator.GatewayEvaluatorAuthoringModel;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibratedRubricPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CopilotSessionStore;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EffectiveRubricConfigurationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagActiveDocumentQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillVersionPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagMetrics;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagRetrievalService;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.context.CopilotContextAssembler;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.context.CopilotContextLimits;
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
 * Cableado del copiloto de calibración: contexto, prompt, validación del parche y la tarea {@code COPILOT_TURN} de la
 * cola. Los topes salen de {@code llm.copilot.*} y de {@code llm.calibration-copilot.max-output-tokens}.
 *
 * <p>Recuperación de materiales: {@code RagChatService} arma su {@link RagRetrievalService} por dentro, así que no
 * hay bean de {@code MaterialRetrievalPort}. Acá se expone uno, con los mismos beans de infraestructura (almacén
 * vectorial, búsqueda léxica, política de respaldo y métricas). Es el único bean de ese puerto y ningún otro componente
 * lo inyecta, así que no hay ambigüedad y {@code RagChatService} no cambia. El copiloto usa solo el camino léxico
 * (consulta sin vector), que no llama a ningún proveedor de embeddings.
 *
 * <p>El modelo sale de {@link GatewayEvaluatorAuthoringModel#forFunction}: misma instancia de cableado, función
 * {@code CALIBRATION_COPILOT}. No se registra un bean del puerto para no ambiguar a los llamadores actuales.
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
   * @return armado del prompt del usuario de cada turno
   */
  @Bean
  public CopilotPromptBuilder copilotPromptBuilder(CopilotPromptLimits limits) {
    return new CopilotPromptBuilder(limits);
  }

  /**
   * @param vectorStore almacén vectorial (solo se usa en el camino denso, que el copiloto no usa)
   * @param lexicalSearch búsqueda léxica del modo sin IA
   * @param supportPolicies política de respaldo vigente
   * @param metrics métricas de recuperación
   * @return recuperación de fragmentos del RAG, por el camino léxico
   */
  @Bean
  public MaterialRetrievalPort copilotMaterialRetrieval(
      VectorStorePort vectorStore,
      LexicalSearchPort lexicalSearch,
      SupportPolicyPort supportPolicies,
      RagMetrics metrics) {
    return new RagRetrievalService(vectorStore, lexicalSearch, supportPolicies, metrics);
  }

  /**
   * @param retrieval recuperación de fragmentos del RAG
   * @param documents documentos RAG activos de la cohorte
   * @param calibrations rúbrica de la calibración vigente
   * @param rubrics dimensiones efectivas de una versión de rúbrica
   * @param skills asociaciones y versiones de skills
   * @param limits topes del contexto
   * @return ensamblador del contexto de cada turno
   */
  @Bean
  public CopilotContextAssembler copilotContextAssembler(
      MaterialRetrievalPort retrieval,
      RagActiveDocumentQueryPort documents,
      CalibratedRubricPort calibrations,
      EffectiveRubricConfigurationPort rubrics,
      SkillVersionPort skills,
      CopilotContextLimits limits) {
    return new CopilotContextAssembler(retrieval, documents, calibrations, rubrics, skills, limits);
  }

  /**
   * @param generator modelo del asistente, del que sale la instancia de la función CALIBRATION_COPILOT
   * @param store sesiones y turnos
   * @param assembler contexto del curso
   * @param limits topes del prompt
   * @param maxOutputTokens tope de salida por llamada
   * @param mapper serializador JSON
   * @param clock reloj del sistema
   * @return la tarea {@code COPILOT_TURN} de la cola
   */
  @Bean
  public CopilotTurnTask copilotTurnTask(
      GatewayEvaluatorAuthoringModel generator,
      CopilotSessionStore store,
      CopilotContextAssembler assembler,
      CopilotPromptLimits limits,
      @Value("${llm.calibration-copilot.max-output-tokens:2000}") int maxOutputTokens,
      ObjectMapper mapper,
      Clock clock) {
    return new CopilotTurnTask(generator.forFunction(ModelFunction.CALIBRATION_COPILOT), store, assembler, limits,
        maxOutputTokens, mapper, clock);
  }
}
