package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Activación y límites del cuaderno del alumno (`llm.notebook.*`). El
 * cuaderno es el chat del agente con las fuentes que el alumno elige, así que
 * además de su propio interruptor necesita el del chat. */
@Component
public class NotebookSettings {
  /** Si el cuaderno está encendido. */
  private final boolean notebookEnabled;
  /** Si el chat del agente está encendido. */
  private final boolean chatEnabled;
  /** Fuentes propias que puede tener un alumno en un cuaderno. */
  private final int ownSourcesLimit;
  /** Tamaño máximo de un archivo propio, en bytes. */
  private final long fileBytesLimit;

  /** @param enabledParam si el cuaderno está encendido
   * @param chatEnabledParam si el chat del agente está encendido
   * @param maxOwnSourcesParam fuentes propias por cuaderno
   * @param maxFileBytesParam tamaño máximo de un archivo propio, en bytes */
  public NotebookSettings(
      @Value("${llm.agent.notebook.enabled:false}") boolean enabledParam,
      @Value("${llm.agent.chat.enabled:true}") boolean chatEnabledParam,
      @Value("${llm.agent.notebook.max-own-sources:10}") int maxOwnSourcesParam,
      @Value("${llm.agent.notebook.max-file-bytes:20971520}") long maxFileBytesParam) {
    this.notebookEnabled = enabledParam;
    this.chatEnabled = chatEnabledParam;
    this.ownSourcesLimit = maxOwnSourcesParam;
    this.fileBytesLimit = maxFileBytesParam;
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
}
