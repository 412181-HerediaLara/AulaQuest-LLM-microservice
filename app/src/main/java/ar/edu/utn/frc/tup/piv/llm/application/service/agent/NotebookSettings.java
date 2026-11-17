package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Activación y límites del cuaderno del alumno (`llm.notebook.*`). El
 * cuaderno es el chat del agente con las fuentes que el alumno elige, así que
 * además de su propio interruptor necesita el del chat. */
@Component
public class NotebookSettings {
  /** Caracteres máximos de una nota si no se configura otro valor. */
  private static final int DEFAULT_NOTE_CHARS = 100_000;
  /** Si el cuaderno está encendido. */
  private final boolean notebookEnabled;
  /** Si el chat del agente está encendido. */
  private final boolean chatEnabled;
  /** Fuentes propias que puede tener un alumno en un cuaderno. */
  private final int ownSourcesLimit;
  /** Tamaño máximo de un archivo propio, en bytes. */
  private final long fileBytesLimit;
  /** Caracteres máximos de una nota propia. */
  private final int noteCharsLimit;

  /** @param enabledParam si el cuaderno está encendido
   * @param chatEnabledParam si el chat del agente está encendido
   * @param maxOwnSourcesParam fuentes propias por cuaderno
   * @param maxFileBytesParam tamaño máximo de un archivo propio, en bytes
   * @param maxNoteCharsParam caracteres máximos de una nota propia */
  @Autowired
  public NotebookSettings(
      @Value("${llm.agent.notebook.enabled:false}") boolean enabledParam,
      @Value("${llm.agent.chat.enabled:true}") boolean chatEnabledParam,
      @Value("${llm.agent.notebook.max-own-sources:10}") int maxOwnSourcesParam,
      @Value("${llm.agent.notebook.max-file-bytes:20971520}") long maxFileBytesParam,
      @Value("${llm.agent.notebook.max-note-chars:100000}") int maxNoteCharsParam) {
    this.notebookEnabled = enabledParam;
    this.chatEnabled = chatEnabledParam;
    this.ownSourcesLimit = maxOwnSourcesParam;
    this.fileBytesLimit = maxFileBytesParam;
    this.noteCharsLimit = maxNoteCharsParam;
  }

  /** Con el máximo de una nota por defecto.
   * @param enabledParam si el cuaderno está encendido
   * @param chatEnabledParam si el chat del agente está encendido
   * @param maxOwnSourcesParam fuentes propias por cuaderno
   * @param maxFileBytesParam tamaño máximo de un archivo propio, en bytes */
  public NotebookSettings(boolean enabledParam, boolean chatEnabledParam, int maxOwnSourcesParam,
      long maxFileBytesParam) {
    this(enabledParam, chatEnabledParam, maxOwnSourcesParam, maxFileBytesParam, DEFAULT_NOTE_CHARS);
  }

  /** @return si el cuaderno responde: necesita el suyo y el del chat */
  public boolean enabled() {
    return notebookEnabled && chatEnabled;
  }

  /** @return fuentes propias por cuaderno */
  public int maxOwnSources() {
    return ownSourcesLimit;
  }

  /** @return tamaño máximo de un archivo propio, en bytes */
  public long maxFileBytes() {
    return fileBytesLimit;
  }

  /** @return caracteres máximos de una nota propia */
  public int maxNoteChars() {
    return noteCharsLimit;
  }
}
