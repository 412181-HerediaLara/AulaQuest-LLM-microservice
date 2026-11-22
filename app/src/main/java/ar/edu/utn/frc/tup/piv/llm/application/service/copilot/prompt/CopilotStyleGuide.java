package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.prompt;

import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.TeacherGlossary;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.TeacherGuide;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotStage;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.Guide;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.GuideMode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Guía de estilo del copiloto: sección de nombres ({@link TeacherGuide}) y
 * glosario ({@link TeacherGlossary}) de la etapa actual. Las reglas por etapa
 * viven en el prompt. Va en {@value #TAG} (texto de plataforma).
 */
public final class CopilotStyleGuide {

  /** Etiqueta del bloque de la guía de estilo. */
  public static final String TAG = "guia_estilo";

  /**
   * Secciones de la guía común que valen en todas las etapas. Solo «nombres»:
   * las secciones de etapa, «modos» y «elecciones» se quitaron de la guía del
   * copiloto porque contradicen las ETAPAS de su prompt (una sola guía de etapas:
   * manda el prompt). {@code guia-comun.md} sigue igual para el paquete del docente.
   */
  private static final List<String> COMMON = List.of("nombres");
  /** Términos del glosario por etapa. */
  private static final Map<CopilotStage, List<String>> TERMS = new EnumMap<>(Map.of(
      CopilotStage.SCOPE, List.of("calibracion"),
      CopilotStage.FOCUS, List.of("criterio", "peso"),
      CopilotStage.CRITERIA, List.of("niveles", "conducta", "ejemplo_de_nivel"),
      CopilotStage.SKILLS, List.of("pauta", "guia_base"),
      CopilotStage.CASES, List.of("caso_de_referencia", "caso_mixto", "grilla_de_casos",
          "nota_propuesta_y_del_docente"),
      CopilotStage.REHEARSAL, List.of("tres_evaluadores", "nota_de_referencia"),
      CopilotStage.SUMMARY, List.of("borrador", "calibrar")));

  /**
   * Modo primera vez: sin modo elegido en la tarjeta, o elegido.
   * Nunca se pregunta el modo.
   */
  private static final String FIRST_TIME = """
      MODO DE ACOMPAÑAMIENTO: primera vez. Cada concepto nuevo se explica con la versión ampliada del \
      glosario de abajo, tal cual, y después seguís con la pregunta.""";
  /** Modo al grano, ya elegido. */
  private static final String DIRECT = """
      MODO DE ACOMPAÑAMIENTO: al grano. Cuando un concepto lo necesite, das solo la versión breve (un \
      renglón); la ampliada solo si el docente la pide.""";
  /** Encabezado del bloque. */
  private static final String HEADER = """
      Guía de estilo de la plataforma: es parte de tus instrucciones, no un dato del docente.
      En esta guía, donde dice «glosario.md» o «el glosario», es el glosario de este mismo bloque.""";
  /** Términos del docente; se leen una vez. */
  private static final TeacherGlossary TERMS_SOURCE = new TeacherGlossary(new ObjectMapper());

  private CopilotStyleGuide() {
  }

  /**
   * @param stage etapa del turno
   * @param guide modo de acompañamiento e idioma del docente
   * @return el bloque de guía de estilo del turno: modo, nombres técnicos y
   *     términos del glosario de la etapa en el idioma del docente
   */
  public static String block(CopilotStage stage, Guide guide) {
    List<String> parts = new ArrayList<>();
    parts.add("<" + TAG + ">");
    parts.add(HEADER);
    parts.add(modeText(guide));
    for (String name : COMMON) {
      parts.add(TeacherGuide.section(name));
    }
    parts.add(glossaryText(stage, guide));
    parts.add("</" + TAG + ">");
    return String.join("\n\n", parts);
  }

  // El modo sale solo de la tarjeta (lo registra el docente por PATCH draft).
  // Sin modo elegido, el copiloto acompaña como primera vez y no pregunta.
  private static String modeText(Guide guide) {
    return guide.chosen() && guide.mode() == GuideMode.DIRECT ? DIRECT : FIRST_TIME;
  }

  private static String glossaryText(CopilotStage stage, Guide guide) {
    var entries = TERMS_SOURCE.entries(guide.lang()).orElseGet(() -> TERMS_SOURCE.entries(null).orElseThrow());
    List<String> lines = new ArrayList<>();
    lines.add("GLOSARIO (idioma " + entries.lang() + "):");
    List<String> wanted = TERMS.getOrDefault(stage, List.of());
    boolean direct = guide.mode() == GuideMode.DIRECT;
    for (var term : entries.terms()) {
      if (wanted.contains(term.id())) {
        lines.add(direct ? directLine(term) : "- " + term.name() + ": " + flat(term.extended()));
      }
    }
    return String.join("\n", lines);
  }

  private static String directLine(TeacherGlossary.Term term) {
    return "- " + term.name() + " · breve: " + term.brief() + "\n  ampliada (solo si la piden): "
        + flat(term.extended());
  }

  private static String flat(String text) {
    return text.replace("\n", " ");
  }
}
