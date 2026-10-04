package ar.edu.utn.frc.tup.piv.llm.configuration;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.generator.InMemoryGeneratorMaterialAdapter;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GeneratorMaterialPort;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.MaterialDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.SourceFragment;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.type.AnnotatedTypeMetadata;

/**
 * Material en memoria para la demo local del generador (EP-11·H03-T0c). El
 * bean solo existe si {@value #MATERIAL_PATH_PROPERTY} apunta a un JSON de
 * documentos y fragmentos; sin la propiedad el contexto arranca como hoy.
 */
@Configuration
public class GeneratorDemoMaterialConfiguration {

  /** Ruta del JSON con el material de la demo. */
  public static final String MATERIAL_PATH_PROPERTY = "llm.generator.demo-material.path";

  /** Lector del JSON del material; solo tiene campos planos, sin módulos extra. */
  private static final ObjectMapper JSON = new ObjectMapper();

  /**
   * Carga el material de la demo desde la ruta configurada.
   *
   * @param environment entorno con la propiedad de la ruta
   * @return puerto de lectura del material cargado
   */
  @Bean
  @Conditional(MaterialPathConfigured.class)
  GeneratorMaterialPort generatorDemoMaterial(Environment environment) {
    return load(Path.of(environment.getRequiredProperty(MATERIAL_PATH_PROPERTY).trim()));
  }

  /**
   * Lee el archivo y carga documentos y fragmentos en el adaptador en memoria.
   * Falla con un mensaje claro si el archivo no existe, no es JSON válido o no
   * declara curso-cohorte ni documentos.
   *
   * @param path ruta del material
   * @return puerto cargado con el material del archivo
   */
  static GeneratorMaterialPort load(Path path) {
    if (!Files.isRegularFile(path)) {
      throw new IllegalStateException("El material de la demo no existe en la ruta " + path);
    }
    DemoMaterial file;
    try {
      file = JSON.readValue(Files.readString(path), DemoMaterial.class);
    } catch (IOException exception) {
      throw new IllegalStateException("El material de la demo no es un JSON válido: " + path, exception);
    }
    requireComplete(file, path);
    InMemoryGeneratorMaterialAdapter material = new InMemoryGeneratorMaterialAdapter();
    file.documents().forEach(document -> addDocument(material, file.courseCohortId(), document));
    return material;
  }

  private static void addDocument(
      InMemoryGeneratorMaterialAdapter material, UUID courseCohortId, DemoDocument document) {
    material.addDocument(
        courseCohortId, new MaterialDocument(document.id(), document.name(), document.pageCount()));
    document.fragments().forEach(fragment -> material.addFragment(fragmentOf(document, fragment)));
  }

  private static SourceFragment fragmentOf(DemoDocument document, DemoFragment fragment) {
    return new SourceFragment(
        fragment.id(),
        document.id(),
        document.name(),
        fragment.pageNumber(),
        fragment.chunkIndex(),
        fragment.text());
  }

  private static void requireComplete(DemoMaterial file, Path path) {
    if (file.courseCohortId() == null || file.documents() == null || file.documents().isEmpty()) {
      throw new IllegalStateException("El material de la demo está incompleto: " + path);
    }
  }

  /** Registra el material solo si la ruta está definida y no vacía. */
  static final class MaterialPathConfigured implements Condition {

    @Override
    public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
      String path = context.getEnvironment().getProperty(MATERIAL_PATH_PROPERTY);
      return path != null && !path.isBlank();
    }
  }

  /**
   * Archivo de material de la demo.
   *
   * @param courseCohortId curso-cohorte dueño del material
   * @param documents documentos con sus fragmentos
   */
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  record DemoMaterial(UUID courseCohortId, List<DemoDocument> documents) { }

  /**
   * Documento del material.
   *
   * @param id identificador del documento
   * @param name nombre visible
   * @param pageCount cantidad de páginas
   * @param fragments fragmentos del documento
   */
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  record DemoDocument(UUID id, String name, int pageCount, List<DemoFragment> fragments) { }

  /**
   * Fragmento de texto de un documento.
   *
   * @param id identificador del fragmento
   * @param pageNumber página de origen
   * @param chunkIndex posición dentro del documento
   * @param text texto del fragmento
   */
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  record DemoFragment(UUID id, int pageNumber, int chunkIndex, String text) { }
}
