package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.EvaluatorSkillDirective;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorSkillDirectivePort;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Directivas de las skills activas del curso que entran en el prompt del
 * evaluador de intentos (US #7638). Apagado, sin curso o sin skills, no
 * agrega nada: el prompt queda igual. Solo lee; un fallo degrada a ninguna. */
@Component
public class EvaluatorSkillDirectives {
  /** Encabezado de la sección de directivas dentro del prompt de sistema. */
  static final String HEADING = "\nPAUTAS DEL CURSO PARA ESTA EVALUACIÓN:\n";
  /** Control y formato Unicode, más los separadores de línea y párrafo:
   * \p{Cntrl} solo cubre ASCII y deja pasar U+0085, U+2028 y U+2029. */
  private static final Pattern CONTROL = Pattern.compile("[\\p{Cc}\\p{Zl}\\p{Zp}\\p{Cf}]");
  /** Logger para las directivas omitidas y los fallos de lectura. */
  private static final Logger LOG = LoggerFactory.getLogger(EvaluatorSkillDirectives.class);

  /** Catálogo y activación de skills por curso. */
  private final EvaluatorSkillDirectivePort skills;
  /** Si las skills entran en la evaluación de intentos. */
  private final boolean enabled;
  /** Tope de caracteres de la instrucción de una skill. */
  private final int maxCharsPerSkill;
  /** Tope de caracteres de todas las instrucciones juntas. */
  private final int maxTotalChars;

  /** @param skillsParam catálogo y activación de skills por curso
   * @param enabledParam si las skills entran en la evaluación de intentos
   * @param maxCharsPerSkillParam tope de caracteres por instrucción
   * @param maxTotalCharsParam tope de caracteres de todas las instrucciones */
  public EvaluatorSkillDirectives(
      EvaluatorSkillDirectivePort skillsParam,
      @Value("${llm.evaluation.skills.enabled:false}") boolean enabledParam,
      @Value("${llm.evaluation.skills.max-chars-per-skill:500}") int maxCharsPerSkillParam,
      @Value("${llm.evaluation.skills.max-total-chars:2000}") int maxTotalCharsParam) {
    this.skills = skillsParam;
    this.enabled = enabledParam;
    this.maxCharsPerSkill = maxCharsPerSkillParam;
    this.maxTotalChars = maxTotalCharsParam;
  }

  /** @param courseCohortId curso/cohorte del intento evaluado
   * @return las directivas que entran, ordenadas por clave; vacías si no hay */
  public Resolved resolve(UUID courseCohortId) {
    if (!enabled || courseCohortId == null) {
      return Resolved.NONE;
    }
    List<EvaluatorSkillDirective> active;
    try {
      active = skills.findActiveDirectives(courseCohortId);
    } catch (RuntimeException failure) {
      // Sin skills se sigue evaluando con la rúbrica: no se frena la nota.
      LOG.warn("No se pudieron leer las skills del curso {}; se evalúa sin ellas [error={}]",
          courseCohortId, failure.getClass().getSimpleName());
      // El stack solo a DEBUG: sirve para diagnosticar un error de
      // programación.
      LOG.debug("Detalle del fallo al leer las skills del curso {}", courseCohortId, failure);
      return Resolved.NONE;
    }
    return withinLimits(courseCohortId, active);
  }

  /** Topes en code points; el total cuenta la sección entera tal como entra
   * al prompt: encabezado, nombre de cada skill y su instrucción.
   * @param courseCohortId curso/cohorte, solo para el aviso de omitidas
   * @param active skills activas del curso, ordenadas por clave
   * @return las directivas que entran; vacías si no entra ninguna */
  private Resolved withinLimits(UUID courseCohortId, List<EvaluatorSkillDirective> active) {
    List<String> lines = new ArrayList<>();
    List<String> instructions = new ArrayList<>();
    List<String> omitted = new ArrayList<>();
    int total = codePoints(HEADING);
    for (EvaluatorSkillDirective skill : active) {
      String instruction = singleLine(skill.systemInstruction());
      if (instruction.isEmpty()) {
        continue;
      }
      String line = "- [" + singleLine(skill.name()) + "]: " + instruction + "\n";
      // Una directiva entra entera o no entra: cortada puede cambiar de
      // sentido.
      if (codePoints(instruction) > maxCharsPerSkill || total + codePoints(line) > maxTotalChars) {
        omitted.add(skill.skillKey());
        continue;
      }
      total += codePoints(line);
      instructions.add(instruction);
      lines.add(line);
    }
    if (!omitted.isEmpty()) {
      LOG.warn("Skills del curso {} omitidas del prompt por superar el límite de contexto: {}",
          courseCohortId, omitted);
    }
    if (lines.isEmpty()) {
      return Resolved.NONE;
    }
    return new Resolved(HEADING + String.join("", lines), List.copyOf(instructions));
  }

  /** Saltos de línea y control pasan a espacio: una directiva no puede abrir
   * otra sección ni imitar la estructura del prompt.
   * @param text nombre o instrucción de la skill; puede ser null
   * @return el texto en una sola línea, sin espacios repetidos */
  static String singleLine(String text) {
    if (text == null) {
      return "";
    }
    return CONTROL.matcher(text).replaceAll(" ").replaceAll(" {2,}", " ").strip();
  }

  private static int codePoints(String text) {
    return text.codePointCount(0, text.length());
  }

  /** @param section texto que se agrega al prompt de sistema; vacío si no hay
   * @param instructions instrucciones incluidas, para el control de fugas */
  public record Resolved(String section, List<String> instructions) {
    /** Sin directivas: el prompt queda igual. */
    public static final Resolved NONE = new Resolved("", List.of());

    /** Copia la lista para que el resultado sea inmutable. */
    public Resolved {
      instructions = List.copyOf(instructions);
    }
  }
}
