package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.TutorIntentClassifier;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.StudentKeyFailures;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.StudentKeyUse;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SummaryPlanPort;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.SummaryPlan;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.TutorProfile;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicyPort;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Dependencias del cuaderno que el chat del agente necesita: la búsqueda
 * combinada sobre el material del curso y las fuentes propias del alumno, y
 * las fuentes propias que ya están listas para responder. Es una sola pieza
 * para que el chat del agente no dependa de tres servicios del cuaderno. */
@Component
public class NotebookRuntime {
  /** Búsqueda combinada y política de respaldo vigente. */
  private final NotebookRetrieval retrieval;
  /** Fuentes propias del alumno y su estado. */
  private final NotebookSourceService sources;
  /** Política de respaldo que fija el ADMIN. */
  private final SupportPolicyPort policies;
  /** Perfil del profesor que eligió el alumno. */
  private final TutorProfileService profiles;
  /** Estado de las preguntas, para cancelarlas. */
  private final NotebookTurnService turns;
  /** Largo máximo de un resumen (SDD 19, F10). */
  private final int summaryLimit;
  /** Clasificador de intención del tutor (capa 4). */
  private TutorIntentClassifier classifier = TutorIntentClassifier.disabled();
  /** Con qué key responde el cuaderno, o {@code null} si siempre es la del curso. */
  private NotebookKeyResolver keyResolver;
  /** Planes de los resúmenes (SDD 22), o {@code null} si no están desplegados. */
  private SummaryPlanService summaryPlans;

  /** @param retrievalParam búsqueda combinada sobre ambos corpus
   * @param sourcesParam fuentes propias del alumno
   * @param policiesParam política de respaldo vigente
   * @param profilesParam perfil del profesor que eligió el alumno
   * @param turnsParam estado de las preguntas, para cancelarlas
   * @param summaryMaxCharsParam largo máximo de un resumen */
  public NotebookRuntime(NotebookRetrieval retrievalParam, NotebookSourceService sourcesParam,
      SupportPolicyPort policiesParam, TutorProfileService profilesParam, NotebookTurnService turnsParam,
      @Value("${llm.agent.notebook.summary-max-chars:4000}") int summaryMaxCharsParam) {
    this.retrieval = retrievalParam;
    this.sources = sourcesParam;
    this.policies = policiesParam;
    this.profiles = profilesParam;
    this.turns = turnsParam;
    this.summaryLimit = summaryMaxCharsParam;
  }

  /** Fragmentos recuperados para responder una pregunta del cuaderno.
   *
   * @param evidence fragmentos que respaldan la respuesta
   * @param nearby fragmentos cercanos cuando no hay respaldo suficiente */
  public record Retrieved(List<DocumentChunk> evidence, List<DocumentChunk> nearby) {
    /** Copia defensiva para que nadie altere el resultado. */
    public Retrieved {
      evidence = List.copyOf(evidence);
      nearby = List.copyOf(nearby);
    }
  }

  /** @param courseCohortId cohorte
   * @param student alumno autenticado
   * @param question texto de la consulta
   * @param courseDocuments documentos del curso permitidos
   * @param ownSources fuentes propias permitidas
   * @return fragmentos de evidencia o cercanos */
  public Retrieved retrieve(UUID courseCohortId, CallerIdentity student, String question,
      Set<UUID> courseDocuments, Set<UUID> ownSources) {
    var query = new NotebookRetrieval.Query(courseCohortId, student, question, courseDocuments,
        ownSources);
    var result = retrieval.retrieve(query, policies.current());
    return new Retrieved(result.evidence(), result.nearby());
  }

  /** Registra que la pregunta empieza; 409 si el alumno ya la canceló.
   * @param courseCohortId cohorte
   * @param student alumno autenticado
   * @param key Idempotency-Key del turno */
  public void beginTurn(UUID courseCohortId, CallerIdentity student, UUID key) {
    turns.begin(courseCohortId, student, key);
  }

  /** Corta el turno con un 409 si el alumno lo canceló.
   * @param courseCohortId cohorte
   * @param learnerId alumno
   * @param key Idempotency-Key del turno */
  public void checkpoint(UUID courseCohortId, UUID learnerId, UUID key) {
    turns.checkpoint(courseCohortId, learnerId, key);
  }

  /** @param courseCohortId cohorte
   * @param learnerId alumno
   * @param key Idempotency-Key del turno
   * @return {@code false} si el alumno la canceló antes: no hay que guardarla */
  public boolean completeTurn(UUID courseCohortId, UUID learnerId, UUID key) {
    return turns.complete(courseCohortId, learnerId, key);
  }

  /** @param courseCohortId cohorte
   * @param learnerId alumno
   * @param key Idempotency-Key del turno
   * @param lease plazo de la toma */
  public void claimTurn(UUID courseCohortId, UUID learnerId, UUID key, Duration lease) {
    turns.claim(courseCohortId, learnerId, key, lease);
  }

  /** @param courseCohortId cohorte
   * @param learnerId alumno
   * @param key Idempotency-Key del turno que falló */
  public void releaseTurn(UUID courseCohortId, UUID learnerId, UUID key) {
    turns.release(courseCohortId, learnerId, key);
  }

  /** @return largo máximo de un resumen, en caracteres */
  public int summaryMaxChars() {
    return summaryLimit;
  }

  /** Usa el clasificador de intención del tutor; sin él, la capa 4 no corta.
   * @param classifierParam clasificador de intención del tutor */
  @Autowired(required = false)
  public void useIntentClassifier(TutorIntentClassifier classifierParam) {
    this.classifier = classifierParam;
  }

  /** Decide con qué key responde; sin él, siempre con la del curso.
   * @param keysParam con qué key responde el cuaderno */
  @Autowired(required = false)
  public void useKeyResolver(NotebookKeyResolver keysParam) {
    this.keyResolver = keysParam;
  }

  /** Guarda y lee los planes de los resúmenes; sin él, los resúmenes no llevan plan.
   * @param plansParam planes de los resúmenes */
  @Autowired(required = false)
  public void useSummaryPlans(SummaryPlanService plansParam) {
    this.summaryPlans = plansParam;
  }

  /** @param courseCohortId cohorte
   * @param learnerId alumno
   * @param messageId resumen
   * @return el plan de ese resumen, si lo tiene */
  public java.util.Optional<SummaryPlan> summaryPlan(UUID courseCohortId, UUID learnerId, UUID messageId) {
    return summaryPlans == null ? java.util.Optional.empty()
        : summaryPlans.find(courseCohortId, learnerId, messageId).map(SummaryPlanPort.Stored::plan);
  }

  /** @param courseCohortId cohorte
   * @param learnerId alumno
   * @param messageId resumen recién guardado
   * @param plan plan que propuso el modelo */
  public void saveSummaryPlan(UUID courseCohortId, UUID learnerId, UUID messageId, SummaryPlan plan) {
    if (summaryPlans != null) {
      summaryPlans.saveProposed(courseCohortId, learnerId, messageId, plan);
    }
  }

  /** @param courseCohortId curso
   * @param student alumno autenticado
   * @return la key del alumno, o {@code null} si responde la del curso;
   *     si eligió la suya y no sirve, corta con 424 sin caer al curso */
  public StudentKeyUse studentKey(UUID courseCohortId, CallerIdentity student) {
    if (keyResolver == null) {
      return null;
    }
    var choice = keyResolver.resolve(courseCohortId, student);
    if (choice.blocked()) {
      throw StudentKeyFailures.failed(choice.courseProviders().getFirst(), choice.failure(), null);
    }
    return choice.use();
  }

  /** @param text pregunta del alumno
   * @param timeout plazo que le queda al turno
   * @return la intención del mensaje; si la capa está apagada o falla, sin decidir */
  public TutorIntentClassifier.Classification classify(String text, Duration timeout) {
    return classifier.classify(text, timeout);
  }

  /** @param runtime cuaderno desplegado, o {@code null} si no lo está
   * @param courseCohortId cohorte
   * @param student alumno autenticado
   * @param conversationId conversación, o {@code null} para la por defecto
   * @return el perfil que se aplica; sin cuaderno, el del sistema */
  public static TutorProfile tutorProfileOf(NotebookRuntime runtime, UUID courseCohortId,
      CallerIdentity student, UUID conversationId) {
    return runtime == null ? TutorProfile.SYSTEM
        : runtime.tutorProfile(courseCohortId, student, conversationId);
  }

  /** @param courseCohortId cohorte
   * @param student alumno autenticado
   * @param conversationId conversación, o {@code null} para la por defecto
   * @return el perfil del profesor que se aplica en ese turno */
  public TutorProfile tutorProfile(UUID courseCohortId, CallerIdentity student, UUID conversationId) {
    return profiles.resolve(courseCohortId, student.delegatedUserId(), conversationId).profile();
  }

  /**
   * @param courseCohortId cohorte
   * @param student alumno autenticado
   * @return identificadores de sus fuentes propias listas para responder
   */
  public Set<UUID> readySourceIds(UUID courseCohortId, CallerIdentity student) {
    return sources.readySourceIds(courseCohortId, student);
  }
}
