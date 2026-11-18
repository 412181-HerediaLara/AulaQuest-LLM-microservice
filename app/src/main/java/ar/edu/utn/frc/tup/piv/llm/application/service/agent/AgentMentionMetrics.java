package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import io.micrometer.core.instrument.MeterRegistry;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Métricas del @agente en {@code /actuator/prometheus}: menciones recibidas y
 * su resultado (#4051) y el disyuntor anti-bucle (#4058). Etiquetadas por
 * curso, nunca por hilo, alumno ni texto (cardinalidad y privacidad). */
@Component
public final class AgentMentionMetrics {

  /** Menciones que llegaron al endpoint con un cuerpo válido. */
  static final String RECEIVED = "llm.agent.mentions.received";
  /** Menciones procesadas, por resultado. */
  static final String OUTCOMES = "llm.agent.mentions";
  /** Etiqueta con el resultado de la mención. */
  static final String OUTCOME_TAG = "outcome";
  /** Veces que un hilo abrió el circuito por posible bucle. */
  static final String LOOP_SUSPECTED = "llm.agent.loop.suspected";
  /** Menciones rechazadas porque el hilo ya estaba pausado. */
  static final String LOOP_REJECTED = "llm.agent.loop.rejected";
  /** Citas publicadas por tipo de página del fragmento (SDD 09). */
  static final String CITATIONS_BY_PAGE_TYPE = "llm.agent.citations";
  /** Extractos de cita que no tenían prosa y se armaron con una tabla (SDD 09). */
  static final String EXCERPTS_WITHOUT_PROSE = "llm.agent.excerpts.without.prose";
  /** Páginas repetidas evitadas al agrupar las citas (SDD 09). */
  static final String REPEATED_PAGES_AVOIDED = "llm.agent.citations.repeated.pages.avoided";
  /** Etiqueta con el tipo de página del fragmento citado. */
  static final String PAGE_TYPE_TAG = "page_type";
  /** Valor de {@link #PAGE_TYPE_TAG} para fragmentos sin clasificación. */
  static final String UNKNOWN_PAGE_TYPE = "unknown";
  /** Guardarraíles del cuaderno del alumno que actuaron (SDD 19, F8). */
  static final String NOTEBOOK_GUARDRAILS = "llm.agent.notebook.guardrails";
  /** Etiqueta con la capa del guardarraíl. */
  static final String LAYER_TAG = "layer";
  /** Etiqueta con el motivo del guardarraíl. */
  static final String REASON_TAG = "reason";
  /** Etiqueta con el curso-cohorte de la mención. */
  static final String COURSE_TAG = "course_cohort_id";
  /** Valor de la etiqueta cuando la mención no trae curso o no es un UUID. */
  static final String UNKNOWN_COURSE = "unknown";
  /** Valor de la etiqueta para cursos válidos que superan el tope (#6685). */
  static final String OTHER_COURSE = "other";
  /** Tope de cursos etiquetados por defecto. */
  static final int DEFAULT_MAX_COURSES = 500;
  /** UUID canónico (8-4-4-4-12 hex): lo demás no abre series nuevas (#6685). */
  private static final Pattern CANONICAL_UUID =
      Pattern.compile("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}");

  /** Registro Micrometer, o {@code null} si no hay uno. */
  private final MeterRegistry meters;
  /** Máximo de cursos distintos con serie propia en este proceso. */
  private final int maxCourses;
  /** Cursos que ya tienen serie propia; nunca supera {@link #maxCourses}. */
  private final Set<String> labeledCourses = ConcurrentHashMap.newKeySet();

  /** Sin registro: no cuenta nada. */
  public AgentMentionMetrics() {
    this(null);
  }

  /** @param metersParam registro Micrometer, o {@code null} si no hay uno */
  public AgentMentionMetrics(MeterRegistry metersParam) {
    this(metersParam, DEFAULT_MAX_COURSES);
  }

  /** @param metersParam registro Micrometer, o {@code null} si no hay uno
   * @param maxCoursesParam tope de cursos con serie propia (>= 1) */
  @Autowired
  public AgentMentionMetrics(
      @Autowired(required = false) MeterRegistry metersParam,
      @Value("${llm.agent.metrics.max-courses:500}") int maxCoursesParam) {
    if (maxCoursesParam <= 0) {
      throw new IllegalArgumentException(
          "llm.agent.metrics.max-courses debe ser >= 1: " + maxCoursesParam);
    }
    this.meters = metersParam;
    this.maxCourses = maxCoursesParam;
  }

  /** @param courseCohortId curso-cohorte de la mención recibida */
  public void recordReceived(String courseCohortId) {
    increment(RECEIVED, courseCohortId);
  }

  /** @param outcome resultado de la mención
   * @param courseCohortId curso-cohorte de la mención */
  public void recordOutcome(Outcome outcome, String courseCohortId) {
    if (meters != null) {
      meters.counter(OUTCOMES, OUTCOME_TAG, outcome.tag(), COURSE_TAG, course(courseCohortId))
          .increment();
    }
  }

  /** @param courseCohortId curso-cohorte del hilo que abrió el circuito */
  public void recordLoopSuspected(String courseCohortId) {
    increment(LOOP_SUSPECTED, courseCohortId);
  }

  /** @param courseCohortId curso-cohorte del hilo pausado */
  public void recordLoopRejected(String courseCohortId) {
    increment(LOOP_REJECTED, courseCohortId);
  }

  private void increment(String name, String courseCohortId) {
    if (meters != null) {
      meters.counter(name, COURSE_TAG, course(courseCohortId)).increment();
    }
  }

  /** @param pageType tipo de página del fragmento citado, o {@code null} */
  public void recordCitationByPageType(String pageType) {
    recordCitationByPageType(pageType, 1);
  }

  /** @param pageType tipo de página del fragmento citado, o {@code null}
   * @param count cantidad de citas de ese tipo */
  public void recordCitationByPageType(String pageType, int count) {
    if (meters != null && count > 0) {
      meters.counter(CITATIONS_BY_PAGE_TYPE, PAGE_TYPE_TAG, pageType(pageType)).increment(count);
    }
  }

  /** @param count extractos armados sin prosa disponible */
  public void recordExcerptWithoutProse(int count) {
    if (meters != null && count > 0) {
      meters.counter(EXCERPTS_WITHOUT_PROSE).increment(count);
    }
  }

  /** @param count citas de una misma página que se evitaron publicar */
  public void recordRepeatedPagesAvoided(int count) {
    if (meters != null && count > 0) {
      meters.counter(REPEATED_PAGES_AVOIDED).increment(count);
    }
  }

  /** @param guardrail guardarraíl del cuaderno que actuó */
  public void recordNotebookGuardrail(NotebookGuardrail guardrail) {
    recordNotebookGuardrail(guardrail, 1);
  }

  /** @param guardrail guardarraíl del cuaderno que actuó
   * @param count veces que actuó */
  public void recordNotebookGuardrail(NotebookGuardrail guardrail, int count) {
    if (meters != null && count > 0) {
      meters.counter(NOTEBOOK_GUARDRAILS, LAYER_TAG, guardrail.layer, REASON_TAG, guardrail.reason)
          .increment(count);
    }
  }

  /** @param pageType tipo declarado por el fragmento
   * @return un valor cerrado para la etiqueta, sin cardinalidad libre */
  static String pageType(String pageType) {
    if (pageType == null || pageType.isBlank()) {
      return UNKNOWN_PAGE_TYPE;
    }
    String normalized = pageType.trim().toLowerCase(Locale.ROOT);
    return switch (normalized) {
      case "text", "scanned_text", "table", "figure", "diagram" -> normalized;
      default -> UNKNOWN_PAGE_TYPE;
    };
  }

  /** El curso llega del cuerpo: solo un UUID canónico (en minúsculas) tiene
   * serie propia, y como mucho {@link #maxCourses} cursos distintos; el resto
   * va a {@link #UNKNOWN_COURSE} o {@link #OTHER_COURSE} (#6685).
   * @param courseCohortId curso-cohorte tal como llegó, o {@code null}
   * @return valor acotado para la etiqueta {@code course_cohort_id} */
  String course(String courseCohortId) {
    if (courseCohortId == null) {
      return UNKNOWN_COURSE;
    }
    String trimmed = courseCohortId.trim();
    if (!CANONICAL_UUID.matcher(trimmed).matches()) {
      return UNKNOWN_COURSE;
    }
    String course = trimmed.toLowerCase(Locale.ROOT);
    return labeledCourses.contains(course) || admit(course) ? course : OTHER_COURSE;
  }

  private synchronized boolean admit(String course) {
    if (labeledCourses.size() >= maxCourses) {
      return false;
    }
    labeledCourses.add(course);
    return true;
  }

  /** Guardarraíl del cuaderno del alumno, con la capa y el motivo de sus
   * etiquetas (mismo formato que los del tutor). */
  public enum NotebookGuardrail {
    /** Entrada: la pregunta es sospechosa. */
    INPUT_SUSPICIOUS("input", "suspicious"),
    /** Intención: intenta cambiar las reglas del agente. */
    INTENT_MANIPULATION("intent", "manipulation"),
    /** Intención: insulta o agrede. */
    INTENT_OFFENSIVE("intent", "offensive"),
    /** Intención: ajeno a la materia y sin nada en las fuentes. */
    INTENT_OFF_TOPIC("intent", "off_topic"),
    /** Salida: la respuesta traía más código que el permitido y se ocultó. */
    OUTPUT_CODE_HIDDEN("output", "code_hidden"),
    /** Salida: la respuesta repetía las instrucciones del sistema. */
    OUTPUT_PROMPT_LEAK("output", "prompt_leak"),
    /** Fuente propia: un fragmento trae instrucciones para el modelo. */
    SOURCE_INSTRUCTION_SUSPECT("source", "instruction_suspect"),
    /** Perfil del profesor: el texto del alumno no se aceptó. */
    PROFILE_REJECTED("profile", "rejected");

    /** Valor de la etiqueta {@code layer}. */
    private final String layer;
    /** Valor de la etiqueta {@code reason}. */
    private final String reason;

    NotebookGuardrail(String layerParam, String reasonParam) {
      this.layer = layerParam;
      this.reason = reasonParam;
    }
  }

  /** Resultado de una mención (valores cerrados para la etiqueta). */
  public enum Outcome {
    /** Respondida con fuentes y aprobada por moderación. */
    ANSWERED,
    /** Abstención por respaldo insuficiente, sin invocar al modelo. */
    ABSTAINED,
    /** La moderación bloqueó la respuesta generada. */
    MODERATION_BLOCKED,
    /** La moderación no decidió (PENDING) y la respuesta quedó retenida. */
    MODERATION_HELD,
    /** Cuota diaria agotada (429). */
    QUOTA_EXCEEDED,
    /** Un guardarraíl de entrada cortó la mención (400). */
    GUARDRAIL_BLOCKED,
    /** Descartada por rol del remitente (bot, system, desconocido). */
    DROPPED_ROLE,
    /** Ignorada porque el curso no tiene IA habilitada (FR-011). */
    AI_DISABLED,
    /** Ignorada porque el curso no tiene el agente habilitado (#4050). */
    COURSE_DISABLED,
    /** Abrió el disyuntor anti-bucle (solo para el registro, #4049; el
     * contador propio es {@code llm.agent.loop.suspected}). */
    LOOP_SUSPECTED,
    /** Llegó por evento y falló sin respuesta: se avisa con FAILED (V179). */
    FAILED;

    /** @return valor de la etiqueta {@code outcome} */
    String tag() {
      return name().toLowerCase(Locale.ROOT);
    }
  }
}
