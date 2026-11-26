package io.quarkus.deployment.pkg.steps;

import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;

import io.quarkus.builder.BuildResult;
import io.quarkus.deployment.pkg.builditem.CurateOutcomeBuildItem;
import io.quarkus.deployment.pkg.builditem.JarTreeShakeBuildItem;

/**
 * Result handler of the dependency trim report goals, passed to {@code AugmentAction.performCustomBuild} with
 * {@link JarTreeShakeBuildItem} and {@link CurateOutcomeBuildItem} as the final outputs.
 * <p>
 * The context is a mutable {@code Map<String, Object>} that receives
 * {@link #CLASSES_SHAKEN} as a {@link Boolean} and, if classes were shaken, {@link #REPORT} as a {@code List<String>}
 * of report lines. Only JDK types cross back, since the handler runs in the deployment class loader.
 */
public class DependencyTrimHandler implements BiConsumer<Object, BuildResult> {

    /** Whether the analysis removed classes; if not, no report is produced. */
    public static final String CLASSES_SHAKEN = "classes-shaken";
    /** Report lines. */
    public static final String REPORT = "report";

    @Override
    @SuppressWarnings("unchecked")
    public void accept(Object context, BuildResult buildResult) {
        final Map<String, Object> ctx = (Map<String, Object>) context;
        final JarTreeShakeBuildItem treeShake = buildResult.consume(JarTreeShakeBuildItem.class);
        ctx.put(CLASSES_SHAKEN, treeShake.isClassesShaken());
        if (!treeShake.isClassesShaken()) {
            return;
        }
        final List<String> report = new DependencyTrimReport(treeShake,
                buildResult.consume(CurateOutcomeBuildItem.class).getApplicationModel()).render();
        ctx.put(REPORT, report);
    }
}
