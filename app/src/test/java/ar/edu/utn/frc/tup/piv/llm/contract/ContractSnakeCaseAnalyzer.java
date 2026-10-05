package ar.edu.utn.frc.tup.piv.llm.contract;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Recorre los contratos HTTP de {@code llm-service} y reporta todo nombre de propiedad de body
 * (claves bajo {@code properties}) y todo query param que no viaje en {@code snake_case}.
 *
 * <p>La migración a snake_case mantiene camelCase dentro del servicio y solo cambia el cable HTTP.
 * Este analizador cubre OpenAPI (schemas de {@code components}, schemas inline de
 * {@code requestBody}/{@code responses}, {@code allOf/oneOf/anyOf}, {@code items},
 * {@code additionalProperties} y los {@code required}) y ejemplos JSON de contrato. Los
 * parámetros {@code in: path} e {@code in: header} NO se revisan: no cambian en la migración.
 *
 * <p>El AsyncAPI no se recorre en esta ronda (los eventos quedaron diferidos por decisión del
 * usuario), pero el recorrido de OpenAPI es genérico y acepta un tercer archivo cuando corresponda.
 */
public final class ContractSnakeCaseAnalyzer {

    /** Regla de nombre: snake_case en minúsculas, palabras separadas por un único guion bajo. */
    public static final Pattern SNAKE_CASE_PATTERN =
            Pattern.compile("^[a-z][a-z0-9]*(_[a-z0-9]+)*$");

    private static final List<String> HTTP_METHODS =
            List.of("get", "put", "post", "delete", "options", "head", "patch", "trace");

    /**
     * Claves-dato exentas de la regla snake_case (decisión del usuario, 2026-10-04): una clave de
     * {@code properties} en MAYÚSCULAS es un valor/enum de dato, no un campo (ej. las dimensiones
     * {@code AUTONOMY}, {@code CLARITY}, ... del schema {@code Dimensions}); {@code challengeContext}
     * conserva su nombre por decisión explícita del usuario.
     */
    private static final Pattern DATA_KEY_PATTERN = Pattern.compile("^[A-Z][A-Z0-9_]*$");

    private static final Set<String> DATA_KEY_EXEMPTIONS = Set.of("challengeContext");

    private ContractSnakeCaseAnalyzer() {
    }

    /** Una propiedad o query param que no viaja en snake_case. */
    public record Violation(String source, String pointer, String name, String expected) {

        @Override
        public String toString() {
            return source + ":" + pointer + " -> \"" + name + "\" expected \"" + expected + "\"";
        }
    }

    /** Resultado de analizar un archivo: cantidad de nombres revisados y violaciones encontradas. */
    public record FileResult(String source, int checked, List<Violation> violations) {
    }

    /** {@code snake = camel.replaceAll("([a-z0-9])([A-Z])", "$1_$2").toLowerCase(Locale.ROOT)}. */
    public static String toSnakeCase(String camel) {
        return camel.replaceAll("([a-z0-9])([A-Z])", "$1_$2").toLowerCase(Locale.ROOT);
    }

    public static boolean isSnakeCase(String name) {
        return SNAKE_CASE_PATTERN.matcher(name).matches();
    }

    /** {@code true} si la clave es un dato que no se renombra (valor de enum o exención explícita). */
    public static boolean isDataKey(String name) {
        return DATA_KEY_PATTERN.matcher(name).matches() || DATA_KEY_EXEMPTIONS.contains(name);
    }

    /** Analiza un documento OpenAPI ya parseado (YAML o JSON) cargado como mapas y listas. */
    public static FileResult analyzeOpenApi(String source, Map<String, Object> document) {
        Traversal traversal = new Traversal(source, document);
        traversal.runOpenApi();
        return traversal.toResult();
    }

    /** Analiza las claves de un ejemplo JSON de contrato, recursivamente. */
    public static FileResult analyzeJson(String source, JsonNode document) {
        Traversal traversal = new Traversal(source, Map.of());
        traversal.visitJson("#", document);
        return traversal.toResult();
    }

    /** Renderiza el total de propiedades revisadas por archivo y la lista de violaciones. */
    public static String renderMarkdown(List<FileResult> results) {
        StringBuilder markdown = new StringBuilder();
        markdown.append("# Contratos snake_case\n\n");
        markdown.append("Propiedades de body y query params revisadas por archivo.\n\n");
        markdown.append("| Archivo | Propiedades revisadas | Violaciones |\n");
        markdown.append("| --- | ---: | ---: |\n");
        int totalChecked = 0;
        int totalViolations = 0;
        for (FileResult result : results) {
            totalChecked += result.checked();
            totalViolations += result.violations().size();
            markdown.append("| ").append(result.source())
                    .append(" | ").append(result.checked())
                    .append(" | ").append(result.violations().size())
                    .append(" |\n");
        }
        markdown.append("| **Total** | ").append(totalChecked)
                .append(" | ").append(totalViolations).append(" |\n\n");
        markdown.append("## Violaciones\n\n");
        boolean any = false;
        for (FileResult result : results) {
            for (Violation violation : result.violations()) {
                any = true;
                markdown.append("- ").append(violation).append('\n');
            }
        }
        if (!any) {
            markdown.append("Sin violaciones.\n");
        }
        return markdown.toString();
    }

    /** Estado de un recorrido: acumula nombres revisados y violaciones, y evita seguir un {@code $ref} dos veces. */
    private static final class Traversal {

        private final String source;
        private final Map<String, Object> root;
        private final Set<String> visitedPointers = new HashSet<>();
        private final List<Violation> violations = new ArrayList<>();
        private int checked;

        Traversal(String source, Map<String, Object> root) {
            this.source = source;
            this.root = root;
        }

        void runOpenApi() {
            Map<String, Object> components = asMap(root.get("components"));
            if (components != null) {
                Map<String, Object> schemas = asMap(components.get("schemas"));
                if (schemas != null) {
                    for (Map.Entry<String, Object> schema : schemas.entrySet()) {
                        visitSchema("#/components/schemas/" + escape(schema.getKey()), schema.getValue());
                    }
                }
                Map<String, Object> parameters = asMap(components.get("parameters"));
                if (parameters != null) {
                    for (Map.Entry<String, Object> parameter : parameters.entrySet()) {
                        visitParameter("#/components/parameters/" + escape(parameter.getKey()), parameter.getValue());
                    }
                }
                Map<String, Object> requestBodies = asMap(components.get("requestBodies"));
                if (requestBodies != null) {
                    for (Map.Entry<String, Object> body : requestBodies.entrySet()) {
                        visitRequestBody("#/components/requestBodies/" + escape(body.getKey()), body.getValue());
                    }
                }
                Map<String, Object> responses = asMap(components.get("responses"));
                if (responses != null) {
                    for (Map.Entry<String, Object> response : responses.entrySet()) {
                        visitResponse("#/components/responses/" + escape(response.getKey()), response.getValue());
                    }
                }
            }
            Map<String, Object> paths = asMap(root.get("paths"));
            if (paths != null) {
                for (Map.Entry<String, Object> path : paths.entrySet()) {
                    visitPathItem("#/paths/" + escape(path.getKey()), path.getValue());
                }
            }
        }

        void visitPathItem(String pointer, Object node) {
            Map<String, Object> pathItem = asMap(node);
            if (pathItem == null) {
                return;
            }
            visitParameters(pointer + "/parameters", pathItem.get("parameters"));
            for (String method : HTTP_METHODS) {
                visitOperation(pointer + "/" + method, pathItem.get(method));
            }
        }

        void visitOperation(String pointer, Object node) {
            Map<String, Object> operation = asMap(node);
            if (operation == null) {
                return;
            }
            visitParameters(pointer + "/parameters", operation.get("parameters"));
            visitRequestBody(pointer + "/requestBody", operation.get("requestBody"));
            visitResponses(pointer + "/responses", operation.get("responses"));
        }

        void visitRequestBody(String pointer, Object node) {
            Map<String, Object> requestBody = asMap(node);
            if (requestBody == null || !visitedPointers.add(pointer)) {
                return;
            }
            Object ref = requestBody.get("$ref");
            if (ref instanceof String refValue) {
                resolveAndVisit(refValue, this::visitRequestBody);
                return;
            }
            visitContent(pointer + "/content", requestBody.get("content"));
        }

        void visitResponses(String pointer, Object node) {
            Map<String, Object> responses = asMap(node);
            if (responses == null) {
                return;
            }
            for (Map.Entry<String, Object> response : responses.entrySet()) {
                visitResponse(pointer + "/" + escape(response.getKey()), response.getValue());
            }
        }

        void visitResponse(String pointer, Object node) {
            Map<String, Object> response = asMap(node);
            if (response == null || !visitedPointers.add(pointer)) {
                return;
            }
            Object ref = response.get("$ref");
            if (ref instanceof String refValue) {
                resolveAndVisit(refValue, this::visitResponse);
                return;
            }
            visitContent(pointer + "/content", response.get("content"));
        }

        void visitContent(String pointer, Object node) {
            Map<String, Object> content = asMap(node);
            if (content == null) {
                return;
            }
            for (Map.Entry<String, Object> mediaType : content.entrySet()) {
                Map<String, Object> mediaTypeObject = asMap(mediaType.getValue());
                if (mediaTypeObject != null) {
                    visitSchema(pointer + "/" + escape(mediaType.getKey()) + "/schema",
                            mediaTypeObject.get("schema"));
                }
            }
        }

        void visitParameters(String pointer, Object node) {
            if (node instanceof List<?> list) {
                int index = 0;
                for (Object parameter : list) {
                    visitParameter(pointer + "/" + index, parameter);
                    index++;
                }
            } else if (node instanceof Map) {
                visitParameter(pointer, node);
            }
        }

        void visitParameter(String pointer, Object node) {
            Map<String, Object> parameter = asMap(node);
            if (parameter == null || !visitedPointers.add(pointer)) {
                return;
            }
            Object ref = parameter.get("$ref");
            if (ref instanceof String refValue) {
                resolveAndVisit(refValue, this::visitParameter);
                return;
            }
            if ("query".equals(parameter.get("in")) && parameter.get("name") instanceof String name) {
                checkName(pointer + "/name", name);
            }
        }

        void visitSchema(String pointer, Object node) {
            Map<String, Object> schema = asMap(node);
            if (schema == null || !visitedPointers.add(pointer)) {
                return;
            }
            Object ref = schema.get("$ref");
            if (ref instanceof String refValue) {
                resolveAndVisit(refValue, this::visitSchema);
                return;
            }
            Set<String> propertyNames = new HashSet<>();
            Map<String, Object> properties = asMap(schema.get("properties"));
            if (properties != null) {
                for (Map.Entry<String, Object> property : properties.entrySet()) {
                    String propertyPointer = pointer + "/properties/" + escape(property.getKey());
                    propertyNames.add(property.getKey());
                    checkName(propertyPointer, property.getKey());
                    visitSchema(propertyPointer, property.getValue());
                }
            }
            // Un `required` con un nombre que también figura en `properties` ya se revisó arriba;
            // acá se cubren los `required` huérfanos para no duplicar la violación.
            if (schema.get("required") instanceof List<?> required) {
                for (Object name : required) {
                    if (name instanceof String text && !propertyNames.contains(text)) {
                        checkName(pointer + "/required", text);
                    }
                }
            }
            visitSchemaList(pointer + "/allOf", schema.get("allOf"));
            visitSchemaList(pointer + "/oneOf", schema.get("oneOf"));
            visitSchemaList(pointer + "/anyOf", schema.get("anyOf"));
            visitSchema(pointer + "/items", schema.get("items"));
            visitSchema(pointer + "/additionalProperties", schema.get("additionalProperties"));
        }

        void visitSchemaList(String pointer, Object node) {
            if (node instanceof List<?> list) {
                int index = 0;
                for (Object schema : list) {
                    visitSchema(pointer + "/" + index, schema);
                    index++;
                }
            } else if (node instanceof Map) {
                visitSchema(pointer, node);
            }
        }

        void visitJson(String pointer, JsonNode node) {
            if (node == null) {
                return;
            }
            if (node.isObject()) {
                node.fields().forEachRemaining(field -> {
                    String fieldPointer = pointer + "/" + escape(field.getKey());
                    checkName(fieldPointer, field.getKey());
                    visitJson(fieldPointer, field.getValue());
                });
            } else if (node.isArray()) {
                int index = 0;
                for (JsonNode item : node) {
                    visitJson(pointer + "/" + index, item);
                    index++;
                }
            }
        }

        private <T> void resolveAndVisit(String ref, java.util.function.BiConsumer<String, Object> visitor) {
            if (!ref.startsWith("#/")) {
                return;
            }
            visitor.accept(ref, resolvePointer(ref));
        }

        private Object resolvePointer(String ref) {
            Object current = root;
            for (String rawToken : ref.substring(2).split("/", -1)) {
                String token = rawToken.replace("~1", "/").replace("~0", "~");
                if (current instanceof Map<?, ?> map) {
                    current = map.get(token);
                } else if (current instanceof List<?> list && token.matches("\\d+")) {
                    int index = Integer.parseInt(token);
                    current = index >= 0 && index < list.size() ? list.get(index) : null;
                } else {
                    return null;
                }
            }
            return current;
        }

        private void checkName(String pointer, String name) {
            checked++;
            if (isDataKey(name)) {
                return;
            }
            if (!isSnakeCase(name)) {
                violations.add(new Violation(source, pointer, name, toSnakeCase(name)));
            }
        }

        FileResult toResult() {
            return new FileResult(source, checked, List.copyOf(violations));
        }

        @SuppressWarnings("unchecked")
        private static Map<String, Object> asMap(Object node) {
            return node instanceof Map<?, ?> ? (Map<String, Object>) node : null;
        }

        private static String escape(String token) {
            return token.replace("~", "~0").replace("/", "~1");
        }
    }
}
