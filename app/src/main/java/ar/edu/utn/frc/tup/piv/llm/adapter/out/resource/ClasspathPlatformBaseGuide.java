package ar.edu.utn.frc.tup.piv.llm.adapter.out.resource;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.PlatformBaseGuidePort;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/** La guía de plataforma, versionada con el código en {@code platform-skills/}. */
@Component
public class ClasspathPlatformBaseGuide implements PlatformBaseGuidePort {
  /** Ubicación del texto de la guía de plataforma. */
  static final String RESOURCE = "platform-skills/evaluator-base-guide.md";

  /** Texto leído una sola vez; no cambia mientras corre la aplicación. */
  private final String guideText;

  /** Lee la guía de plataforma del classpath. */
  public ClasspathPlatformBaseGuide() {
    try (var in = new ClassPathResource(RESOURCE).getInputStream()) {
      this.guideText = new String(in.readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException unreadable) {
      throw new UncheckedIOException("No se pudo leer " + RESOURCE, unreadable);
    }
  }

  /** {@inheritDoc} */
  @Override
  public String text() {
    return guideText;
  }
}
