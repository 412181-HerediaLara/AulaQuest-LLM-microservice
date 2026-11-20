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
 * Guía de estilo del copiloto: las mismas secciones de la guía común que usa el
 * paquete del docente ({@link TeacherGuide}) y los términos del glosario
 * ({@link TeacherGlossary}), pero solo los de la etapa actual, para acotar los
 * tokens del turno. Es texto de la plataforma, no un dato del docente: va en el
 * bloque {@value #TAG}, que el delimitador neutraliza si llega en un texto del
 * docente.
 */
public final class CopilotStyleGuide {

  /** Etiqueta del bloque de la guía de estilo. */
  public static final String TAG = "guia_estilo";

  /** Secciones que valen en todas las etapas. */
  private static final List<String> COMMON = List.of("modos", "nombres", "elecciones");
  /** Secciones de la guía común por etapa, además de las comunes. */
  private static final Map<CopilotStage, List<String>> SECTIONS = new EnumMap<>(Map.of(
      CopilotStage.SCOPE, List.of("scope"),
      CopilotStage.FOCUS, List.of("focus"),
      CopilotStage.CRITERIA, List.of("plataforma", "criterios", "niveles"),
      CopilotStage.SKILLS, List.of("plataforma", "pautas"),
      CopilotStage.CASES, List.of("caso_propio", "casos"),
      CopilotStage.REHEARSAL, List.of("plataforma", "revision"),
      CopilotStage.SUMMARY, List.of("revision")));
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

  /** Pregunta con que arranca la sesión mientras el docente no eligió el modo. */
  private static final String ASK_MODE = """
      MODO DE ACOMPAÑAMIENTO: el docente todavía no eligió. En tu próximo mensaje, antes de avanzar, \
      preguntale «¿Es tu primera vez o vamos al grano?» (en su idioma) con las opciones numeradas \
      1) Es mi primera vez: explicame todo 2) Ya lo hice: vamos al grano. Esta pregunta reemplaza a la \
      de la sección de modos. Cuando conteste, registralo con la operación set_guide_mode (mode FIRST_TIME \
      si elige 1, DIRECT si elige 2; lang es, en o pt según su idioma). Si no contesta, asumí 1.""";
  /** Modo primera vez, ya elegido. */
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
   * @return el bloque de guía de estilo del turno: modo, secciones de la guía
   *     común de la etapa y términos del glosario en el idioma del docente
   */
  public static String block(CopilotStage stage, Guide guide) {
    List<String> parts = new ArrayList<>();
    parts.add("<" + TAG + ">");
    parts.add(HEADER);
    parts.add(modeText(guide));
    for (String name : COMMON) {
      parts.add(TeacherGuide.section(name));
    }
    for (String name : SECTIONS.getOrDefault(stage, List.of())) {
      parts.add(TeacherGuide.section(name));
    }
    parts.add(glossaryText(stage, guide));
    parts.add("</" + TAG + ">");
    return String.join("\n\n", parts);
  }

  private static String modeText(Guide guide) {
    if (!guide.chosen()) {
      return ASK_MODE;
    }
    return guide.mode() == GuideMode.FIRST_TIME ? FIRST_TIME : DIRECT;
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
