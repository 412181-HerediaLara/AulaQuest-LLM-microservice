package ar.edu.utn.frc.tup.piv.llm.moderation.api;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.util.ClassUtils;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * EP-08 / H01-06 (CA8): the Gateway only routes {@code /api/llm/**} to this service, so every moderation
 * endpoint must be mapped once, under that prefix. Legacy routes ({@code /moderation/**},
 * {@code /operations/**}, {@code /api/v1/operations/**}) must not come back.
 */
class ModerationRoutePrefixTest {

    private static final String PRIVATE_PREFIX = "${app.api.private-path:/api/llm}/";

    @Test
    void everyModerationRouteLivesUnderTheGatewayPrefix() throws Exception {
        List<String> paths = moderationControllerPaths();

        assertThat(paths).isNotEmpty();
        assertThat(paths).allSatisfy(path -> assertThat(path).startsWith(PRIVATE_PREFIX));
    }

    private static List<String> moderationControllerPaths() throws ClassNotFoundException {
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(RestController.class));

        List<String> paths = new ArrayList<>();
        for (var candidate : scanner.findCandidateComponents("ar.edu.utn.frc.tup.piv.llm.moderation")) {
            Class<?> controller = ClassUtils.forName(candidate.getBeanClassName(), null);
            // A class-level prefix would sit in front of every method path, so it must follow the rule too.
            RequestMapping classMapping = AnnotatedElementUtils.findMergedAnnotation(controller, RequestMapping.class);
            if (classMapping != null) {
                paths.addAll(List.of(classMapping.path()));
            }
            for (Method method : controller.getDeclaredMethods()) {
                RequestMapping mapping = AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class);
                if (mapping != null) {
                    paths.addAll(List.of(mapping.path()));
                }
            }
        }
        return paths;
    }
}
