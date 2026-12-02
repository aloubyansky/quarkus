package io.quarkus.bootstrap.model;

import java.util.Locale;

import io.quarkus.bootstrap.BootstrapConstants;

/**
 * The launch mode an application model is being resolved for.
 * <p>
 * This mirrors {@code io.quarkus.runtime.LaunchMode}, which lives in the Quarkus core runtime and is
 * therefore not visible to the bootstrap resolver. Only the distinctions that affect dependency
 * resolution are represented here.
 */
public enum AppModelLaunchMode {

    /**
     * A production build.
     */
    NORMAL(BootstrapConstants.CONDITIONAL_PROD_DEPENDENCIES, "normal", "prod"),
    /**
     * A production build that is launched by the build tool, such as {@code quarkus:run}. It uses the
     * production profile, but unlike {@link #NORMAL} it does support dev services.
     */
    RUN(BootstrapConstants.CONDITIONAL_RUN_DEPENDENCIES, "run"),
    /**
     * Dev mode, such as {@code quarkus:dev}.
     */
    DEVELOPMENT(BootstrapConstants.CONDITIONAL_DEV_DEPENDENCIES, "development", "dev"),
    /**
     * A test run.
     */
    TEST(BootstrapConstants.CONDITIONAL_TEST_DEPENDENCIES, "test");

    private final String conditionalDependenciesProperty;
    private final String[] names;

    AppModelLaunchMode(String conditionalDependenciesProperty, String... names) {
        this.conditionalDependenciesProperty = conditionalDependenciesProperty;
        this.names = names;
    }

    /**
     * Parses a launch mode name as it may appear in plugin configuration or on a build tool
     * command line. Matching is case-insensitive and accepts the aliases {@code prod} for
     * {@link #NORMAL} and {@code dev} for {@link #DEVELOPMENT}.
     *
     * @param name launch mode name
     * @return the matching launch mode
     * @throws IllegalArgumentException if the name does not match a launch mode
     */
    public static AppModelLaunchMode of(String name) {
        var normalized = name.trim().toLowerCase(Locale.ROOT);
        for (var mode : values()) {
            for (var candidate : mode.names) {
                if (candidate.equals(normalized)) {
                    return mode;
                }
            }
        }
        throw new IllegalArgumentException(
                "'" + name + "' is not a launch mode, expected one of normal (prod), run, development (dev) or test");
    }

    /**
     * The canonical name of this mode.
     *
     * @return canonical name of this mode
     */
    public String getName() {
        return names[0];
    }

    /**
     * Extension descriptor property listing conditional dependencies enabled in this launch mode.
     *
     * @return extension descriptor property name
     */
    public String getConditionalDependenciesProperty() {
        return conditionalDependenciesProperty;
    }
}
