package io.quarkus.maven;

import java.io.File;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.maven.plugin.BuildPluginManager;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugins.annotations.Component;
import org.apache.maven.plugins.annotations.LifecyclePhase;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;
import org.apache.maven.plugins.annotations.ResolutionScope;
import org.eclipse.aether.repository.RemoteRepository;

import io.quarkus.bootstrap.app.CuratedApplication;
import io.quarkus.deployment.pkg.builditem.CurateOutcomeBuildItem;
import io.quarkus.deployment.pkg.builditem.JarTreeShakeBuildItem;
import io.quarkus.deployment.pkg.steps.DependencyTrimHandler;
import io.quarkus.maven.dependency.ArtifactCoords;

/**
 * Reports the runtime dependencies of the application that look unused, to help trim them.
 * <p>
 * It runs the tree-shake analysis of a production build, without packaging the application, and logs the
 * dependencies whose classes are all unreachable and the dependencies without classes. The report is based on static
 * analysis and heuristics, so the application has to be tested after removing a dependency. It doesn't modify the
 * project.
 * <p>
 * If the project has not been compiled in the current Maven invocation, the goal automatically invokes the lifecycle
 * goals up to {@code process-classes} before running the analysis.
 */
@Mojo(name = "dependency-trim", defaultPhase = LifecyclePhase.NONE, requiresDependencyResolution = ResolutionScope.COMPILE_PLUS_RUNTIME, threadSafe = true)
public class DependencyTrimMojo extends QuarkusBootstrapMojo {

    private static final String TREE_SHAKE_MODE = "quarkus.package.jar.tree-shake.mode";
    private static final String JAR_TYPE = "quarkus.package.jar.type";

    @Component
    BuildPluginManager pluginManager;

    /**
     * The project's remote repositories to use for the resolution of plugins and their dependencies.
     */
    @Parameter(defaultValue = "${project.remotePluginRepositories}", readonly = true, required = true)
    List<RemoteRepository> pluginRepos;

    /**
     * A comma-separated list of Maven plugin keys in {@code groupId:artifactId} format
     * (for example {@code org.codehaus.mojo:flatten-maven-plugin}) and/or goal prefixes
     * (for example {@code flatten}) that should be skipped when {@code quarkus:dependency-trim} identifies
     * Maven plugin goals that should be executed before running the analysis.
     * <p>
     * Only the {@code flatten} Maven plugin is skipped by default.
     */
    @Parameter(defaultValue = "org.codehaus.mojo:flatten-maven-plugin")
    Set<String> skipPlugins;

    /**
     * Whether to skip the execution of the goal
     */
    @Parameter(defaultValue = "false", property = "quarkus.dependency.trim.skip")
    boolean skip;

    @Override
    protected boolean beforeExecute() throws MojoExecutionException {
        if (skip) {
            getLog().info("Skipping Quarkus dependency trim report");
            return false;
        }
        if (mavenProject().getPackaging().equals(ArtifactCoords.TYPE_POM)) {
            getLog().info("Type of the artifact is POM, skipping dependency-trim goal");
            return false;
        }
        new AutoCompileSupport(mavenProject(), mavenSession(), pluginManager, pluginRepos,
                repositorySystemSession(), mojoExecution, skipPlugins, getLog())
                .handleAutoCompile(AutoCompileSupport.PRE_COMPILE_PHASES);
        if (!new File(mavenProject().getBuild().getOutputDirectory()).isDirectory()) {
            throw new MojoExecutionException("The application classes were not found in "
                    + mavenProject().getBuild().getOutputDirectory());
        }
        return true;
    }

    @Override
    protected void doExecute() throws MojoExecutionException {
        final Map<String, String> originalProperties = new HashMap<>();
        // tree shaking is forced regardless of the application configuration
        setSystemProperty(TREE_SHAKE_MODE, "classes", originalProperties);
        if (setNativeEnabledIfNativeProfileEnabled()) {
            originalProperties.put("quarkus.native.enabled", null);
        }
        try (CuratedApplication curatedApplication = bootstrapApplication()) {
            Map<String, Object> result = analyze(curatedApplication);
            if (!(Boolean) result.get(DependencyTrimHandler.CLASSES_SHAKEN)) {
                // tree shaking is never performed for a mutable-jar, which is the only remaining reason
                getLog().debug("Tree shaking was not performed, re-running the analysis for a fast-jar");
                setSystemProperty(JAR_TYPE, "fast-jar", originalProperties);
                result = analyze(curatedApplication);
                if (!(Boolean) result.get(DependencyTrimHandler.CLASSES_SHAKEN)) {
                    throw new MojoExecutionException("Tree shaking was not performed for the application");
                }
            }
            logReport(result);
        } finally {
            restoreSystemProperties(originalProperties);
        }
    }

    private Map<String, Object> analyze(CuratedApplication curatedApplication) {
        final Map<String, Object> context = new HashMap<>();
        curatedApplication.createAugmentor().performCustomBuild(DependencyTrimHandler.class.getName(), context,
                JarTreeShakeBuildItem.class.getName(), CurateOutcomeBuildItem.class.getName());
        return context;
    }

    @SuppressWarnings("unchecked")
    private void logReport(Map<String, Object> result) {
        for (String line : (List<String>) result.get(DependencyTrimHandler.REPORT)) {
            getLog().info(line);
        }
    }

    /**
     * Sets a system property, remembering its original value the first time it is set.
     */
    private static void setSystemProperty(String name, String value, Map<String, String> originalProperties) {
        final String original = System.setProperty(name, value);
        if (!originalProperties.containsKey(name)) {
            originalProperties.put(name, original);
        }
    }

    private static void restoreSystemProperties(Map<String, String> originalProperties) {
        for (Map.Entry<String, String> property : originalProperties.entrySet()) {
            if (property.getValue() == null) {
                System.clearProperty(property.getKey());
            } else {
                System.setProperty(property.getKey(), property.getValue());
            }
        }
    }
}
