package ar.edu.utn.frc.tup.piv.llm.adapter.out.generator;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.DraftProducerPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GenerationDraftStore;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.generator.GenerationJobsEnabled;
import ar.edu.utn.frc.tup.piv.llm.application.service.generator.QuestionGenerationService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.DraftRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.ExamPlan;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.ExamPlanner;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GeneratedDraft;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationRequestValidator;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationSpec;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.QuestionDraft;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.ReviewDraft;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.ReviewStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.ReviewedQuestion;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Productor real del borrador: usa {@link QuestionGenerationService} para
 * generar una pregunta por lugar del plan y guarda la versión 1 del borrador
 * con {@link GenerationDraftStore}. Es idempotente por pedido: si ya hay un
 * borrador guardado no vuelve a llamar al modelo, así un reintento del trabajo
 * no duplica el contenido ni consume cupo del proveedor. Solo existe con
 * {@code llm.generator.jobs.producer=real}.
 */
@Component
@GenerationJobsEnabled
@ConditionalOnProperty(
    prefix = "llm.generator.jobs",
    name = "producer",
    havingValue = "real")
public class QuestionDraftProducer implements DraftProducerPort {

  /** Generación de preguntas a partir del material. */
  private final QuestionGenerationService generation;
  /** Persistencia del borrador. */
  private final GenerationDraftStore drafts;
  /** Arma el plan por tipo y dificultad. */
  private final ExamPlanner planner;
  /** Reloj de creación del borrador. */
  private final Clock clock;

  /**
   * Crea el productor real.
   *
   * @param generationParam servicio de generación de preguntas
   * @param draftsParam almacén de borradores
   * @param validatorParam validador del plan del pedido
   * @param clockParam reloj del servicio
   */
  public QuestionDraftProducer(
      QuestionGenerationService generationParam,
      GenerationDraftStore draftsParam,
      GenerationRequestValidator validatorParam,
      Clock clockParam) {
    this.generation = generationParam;
    this.drafts = draftsParam;
    this.planner = new ExamPlanner(validatorParam);
    this.clock = clockParam;
  }

  /** {@inheritDoc}. */
  @Override
  public void produce(GenerationRequest request) {
    if (drafts.findLatest(request.courseCohortId(), request.id()).isPresent()) {
      return;
    }
    GenerationSpec spec = request.spec();
    ExamPlan plan = planner.plan(spec.plan());
    GeneratedDraft generated =
        AiCallScope.with(
            new AiCallAttribution(
                AiCallDomain.GENERATOR, request.courseCohortId(), request.requestedBy()),
            () ->
                generation.generate(
                    new DraftRequest(
                        request.courseCohortId(),
                        spec.scope(),
                        plan,
                        spec.seed(),
                        spec.instructions())));
    ReviewDraft initial =
        ReviewDraft.initial(
            UUID.randomUUID(),
            request.id(),
            request.courseCohortId(),
            request.requestedBy(),
            generated.usage(),
            toQuestions(generated.questions()),
            clock.instant());
    drafts.saveInitialDraftIfAbsent(initial);
  }

  private static List<ReviewedQuestion> toQuestions(List<QuestionDraft> drafts) {
    return IntStream.range(0, drafts.size())
        .mapToObj(index -> toQuestion(drafts.get(index), index + 1))
        .toList();
  }

  private static ReviewedQuestion toQuestion(QuestionDraft draft, int position) {
    var question = draft.question();
    return new ReviewedQuestion(
        UUID.randomUUID(),
        position,
        draft.slot().type(),
        draft.slot().difficulty(),
        question == null ? null : question.statement(),
        question == null ? null : question.answer(),
        ReviewStatus.PENDING,
        false,
        0,
        draft.failureReasons(),
        draft.fragment());
  }
}
