package io.quarkus.maven;

import static org.twdata.maven.mojoexecutor.MojoExecutor.artifactId;
import static org.twdata.maven.mojoexecutor.MojoExecutor.configuration;
import static org.twdata.maven.mojoexecutor.MojoExecutor.executeMojo;
import static org.twdata.maven.mojoexecutor.MojoExecutor.executionEnvironment;
import static org.twdata.maven.mojoexecutor.MojoExecutor.goal;
import static org.twdata.maven.mojoexecutor.MojoExecutor.groupId;
import static org.twdata.maven.mojoexecutor.MojoExecutor.plugin;
import static org.twdata.maven.mojoexecutor.MojoExecutor.version;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import org.apache.commons.lang3.StringUtils;
import org.apache.maven.execution.MavenSession;
import org.apache.maven.model.Plugin;
import org.apache.maven.model.PluginExecution;
import org.apache.maven.plugin.BuildPluginManager;
import org.apache.maven.plugin.MojoExecution;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.descriptor.MojoDescriptor;
import org.apache.maven.plugin.logging.Log;
import org.apache.maven.project.MavenProject;
import org.codehaus.plexus.util.xml.Xpp3Dom;
import org.eclipse.aether.RepositorySystemSession;
import org.eclipse.aether.repository.RemoteRepository;

/**
 * Helper for invoking Maven lifecycle goals required to compile a project before a standalone Quarkus goal runs,
 * unless they have already been executed in the current Maven invocation.
 */
final class AutoCompileSupport {

    private static final Set<String> IGNORED_PHASES = Set.of(
            "pre-clean", "clean", "post-clean");

    static final List<String> PRE_COMPILE_PHASES = List.of(
            "validate",
            "initialize",
            "generate-sources",
            "process-sources",
            "generate-resources",
            "process-resources",
            "compile",
            "process-classes");

    static final List<String> PRE_DEV_MODE_PHASES = List.of(
            "validate",
            "initialize",
            "generate-sources",
            "process-sources",
            "generate-resources",
            "process-resources",
            "compile",
            "process-classes",
            "generate-test-sources",
            "process-test-sources",
            "generate-test-resources",
            "process-test-resources",
            "test-compile");

    private static final String QUARKUS_GENERATE_CODE_GOAL = "generate-code";
    private static final String QUARKUS_GENERATE_CODE_TESTS_GOAL = "generate-code-tests";

    private final MavenProject project;
    private final MavenSession session;
    private final BuildPluginManager pluginManager;
    private final List<RemoteRepository> pluginRepos;
    private final RepositorySystemSession repoSession;
    private final MojoExecution mojoExecution;
    private final Set<String> skipPlugins;
    private final Log log;

    AutoCompileSupport(MavenProject project,
            MavenSession session,
            BuildPluginManager pluginManager,
            List<RemoteRepository> pluginRepos,
            RepositorySystemSession repoSession,
            MojoExecution mojoExecution,
            Set<String> skipPlugins,
            Log log) {
        this.project = project;
        this.session = session;
        this.pluginManager = pluginManager;
        this.pluginRepos = pluginRepos;
        this.repoSession = repoSession;
        this.mojoExecution = mojoExecution;
        this.skipPlugins = skipPlugins == null ? Set.of() : skipPlugins;
        this.log = log;
    }

    /**
     * Invokes Maven project goals up to the last phase in {@code phases}, unless they have already been executed.
     *
     * @param phases lifecycle phases to cover in execution order
     * @throws MojoExecutionException in case of an error
     */
    void handleAutoCompile(List<String> phases) throws MojoExecutionException {
        handleAutoCompile(phases, null, bootstrapId -> Map.of(), false);
    }

    /**
     * Invokes Maven project goals up to the last phase in {@code phases}, unless they have already been executed.
     *
     * @param phases lifecycle phases to cover in execution order
     * @param defaultBootstrapId default bootstrap id if no phase-less {@code generate-code} execution is found
     * @param quarkusGoalParamsSupplier provides extra parameters for Quarkus plugin goals, given the resolved bootstrap id
     * @param ignoreTestCompileErrors whether to log and ignore failures of {@code testCompile} goals
     * @return bootstrap id, or {@code null} if all necessary goals had already been executed
     * @throws MojoExecutionException in case of an error
     */
    String handleAutoCompile(List<String> phases,
            String defaultBootstrapId,
            Function<String, Map<String, String>> quarkusGoalParamsSupplier,
            boolean ignoreTestCompileErrors) throws MojoExecutionException {
        List<String> goals = session.getGoals();
        // check for default goal(s) if none were specified explicitly,
        // see also org.apache.maven.lifecycle.internal.DefaultLifecycleTaskSegmentCalculator
        if (goals.isEmpty() && !StringUtils.isEmpty(project.getDefaultGoal())) {
            goals = List.of(StringUtils.split(project.getDefaultGoal()));
        }
        final String currentGoal = mojoExecution.getMojoDescriptor().getPluginDescriptor().getGoalPrefix() + ":"
                + mojoExecution.getGoal();

        int latestHandledPhaseIndex = -1;
        for (String goal : goals) {
            if (goal.endsWith(currentGoal)) {
                break;
            }
            if (goal.indexOf(':') >= 0 || IGNORED_PHASES.contains(goal)) {
                continue;
            }
            var i = phases.indexOf(goal);
            if (i < 0 || i == phases.size() - 1) {
                // all the necessary goals have already been executed
                return null;
            }
            if (i > latestHandledPhaseIndex) {
                latestHandledPhaseIndex = i;
            }
        }

        final String quarkusPluginId = mojoExecution.getMojoDescriptor().getPluginDescriptor().getId();
        // configured plugin executions by lifecycle phases
        final Map<String, List<PluginExec>> phaseExecutions = new HashMap<>();
        // goals with prefixes on the command line
        final Map<String, Plugin> pluginPrefixes = new HashMap<>();
        String bootstrapId = defaultBootstrapId;
        for (Plugin p : project.getBuildPlugins()) {
            if (p.getExecutions().isEmpty()) {
                continue;
            }
            if (skipPlugins.contains(p.getKey())) {
                if (log.isDebugEnabled()) {
                    log.debug("Skipping " + p.getId() + " execution according to skipPlugins value");
                }
                continue;
            }
            for (PluginExecution e : p.getExecutions()) {
                if (e.getPhase() != null && !phases.contains(e.getPhase())) {
                    // skip executions with phases post target phase, such as install, deploy, site, etc
                    if (log.isDebugEnabled()) {
                        log.debug("Skipping " + e.getId() + " of " + p.getId());
                    }
                    continue;
                }
                String goalPrefix = null;
                if (!e.getGoals().isEmpty()) {
                    goalPrefix = getMojoDescriptor(p, e.getGoals().get(0)).getPluginDescriptor().getGoalPrefix();
                    if (skipPlugins.contains(goalPrefix)) {
                        if (log.isDebugEnabled()) {
                            log.debug("Skipping " + goalPrefix + " execution according to skipPlugins value");
                        }
                        continue;
                    }
                    pluginPrefixes.put(goalPrefix, p);
                    pluginPrefixes.put(p.getId(), p);
                }
                if (e.getPhase() != null) {
                    phaseExecutions.computeIfAbsent(e.getPhase(), k -> new ArrayList<>()).add(new PluginExec(p, goalPrefix, e));
                } else {
                    for (String goal : e.getGoals()) {
                        if (goal.equals(QUARKUS_GENERATE_CODE_GOAL) && p.getId().equals(quarkusPluginId)) {
                            if (phases.contains("compile")) {
                                var clone = e.clone();
                                clone.setGoals(List.of(QUARKUS_GENERATE_CODE_GOAL));
                                // the lowest priority sorts it before the compile phase goals
                                clone.setPriority(Integer.MIN_VALUE);
                                phaseExecutions.computeIfAbsent("compile", k -> new ArrayList<>())
                                        .add(new PluginExec(p, goalPrefix, clone));
                                bootstrapId = e.getId();
                            }
                        } else if (goal.equals(QUARKUS_GENERATE_CODE_TESTS_GOAL) && p.getId().equals(quarkusPluginId)) {
                            if (phases.contains("test-compile")) {
                                var clone = e.clone();
                                clone.setGoals(List.of(QUARKUS_GENERATE_CODE_TESTS_GOAL));
                                // the lowest priority sorts it before the test-compile phase goals
                                clone.setPriority(Integer.MIN_VALUE);
                                phaseExecutions.computeIfAbsent("test-compile", k -> new ArrayList<>())
                                        .add(new PluginExec(p, goalPrefix, clone));
                            }
                        } else {
                            var mojoDescr = getMojoDescriptor(p, goal);
                            if (mojoDescr.getPhase() != null) {
                                if (phases.contains(mojoDescr.getPhase())) {
                                    phaseExecutions.computeIfAbsent(mojoDescr.getPhase(), k -> new ArrayList<>())
                                            .add(new PluginExec(p, goalPrefix, e));
                                }
                            } else {
                                log.warn("Failed to determine the lifecycle phase for " + p.getId() + ":" + goal);
                            }
                        }
                    }
                }
            }
        }
        phaseExecutions.values().forEach(AutoCompileSupport::sortByPriority);

        // Map<pluginId, List<goals>>
        final Map<String, List<String>> executedPluginGoals = new HashMap<>();
        for (String goal : goals) {
            if (goal.endsWith(currentGoal)) {
                break;
            }
            var colon = goal.lastIndexOf(':');
            if (colon >= 0) {
                var plugin = pluginPrefixes.get(goal.substring(0, colon));
                if (plugin != null) {
                    executedPluginGoals.computeIfAbsent(plugin.getId(), k -> new ArrayList<>()).add(goal.substring(colon + 1));
                }
            }
        }

        Map<String, String> quarkusGoalParams = null;
        for (int phaseIndex = latestHandledPhaseIndex + 1; phaseIndex < phases.size(); ++phaseIndex) {
            var executions = phaseExecutions.get(phases.get(phaseIndex));
            if (executions == null) {
                continue;
            }
            for (PluginExec pe : executions) {
                var executedGoals = executedPluginGoals.getOrDefault(pe.plugin.getId(), List.of());
                for (String goal : pe.execution.getGoals()) {
                    if (!executedGoals.contains(goal)) {
                        if (quarkusGoalParams == null) {
                            quarkusGoalParams = quarkusGoalParamsSupplier.apply(bootstrapId);
                        }
                        try {
                            executeGoal(pe, goal,
                                    pe.getPluginId().equals(quarkusPluginId) ? quarkusGoalParams : Map.of());
                        } catch (Throwable t) {
                            if (ignoreTestCompileErrors && goal.equals("testCompile")) {
                                log.error(
                                        "Test compile failed, you will need to fix your tests before you can use continuous testing",
                                        t);
                            } else {
                                throw t;
                            }
                        }
                    }
                }
            }
        }
        return bootstrapId;
    }

    void executeGoal(PluginExec pluginExec, String goal, Map<String, String> params)
            throws MojoExecutionException {
        var msg = new StringBuilder();
        msg.append("Invoking ")
                .append(pluginExec.getPrefix()).append(":")
                .append(pluginExec.plugin.getVersion()).append(":")
                .append(goal);
        if (pluginExec.getExecutionId() != null) {
            msg.append(" (").append(pluginExec.getExecutionId()).append(")");
        }
        msg.append(" @ ").append(project.getArtifactId());
        log.info(msg.toString());
        executeMojo(
                plugin(
                        groupId(pluginExec.plugin.getGroupId()),
                        artifactId(pluginExec.plugin.getArtifactId()),
                        version(pluginExec.plugin.getVersion()),
                        pluginExec.plugin.getDependencies()),
                goal(goal),
                getPluginConfig(pluginExec.plugin, pluginExec.getExecutionId(), goal, params),
                executionEnvironment(
                        project,
                        session,
                        pluginManager));
    }

    private Xpp3Dom getPluginConfig(Plugin plugin, String executionId, String goal, Map<String, String> params)
            throws MojoExecutionException {
        Xpp3Dom mergedConfig = null;
        if (!plugin.getExecutions().isEmpty()) {
            for (PluginExecution exec : plugin.getExecutions()) {
                if (exec.getConfiguration() != null && exec.getGoals().contains(goal)
                        && matchesExecution(executionId, exec.getId())) {
                    mergedConfig = mergedConfig == null ? (Xpp3Dom) exec.getConfiguration()
                            : Xpp3Dom.mergeXpp3Dom(mergedConfig, (Xpp3Dom) exec.getConfiguration(), true);
                }
            }
        }

        if (plugin.getConfiguration() != null) {
            mergedConfig = mergedConfig == null ? (Xpp3Dom) plugin.getConfiguration()
                    : Xpp3Dom.mergeXpp3Dom(mergedConfig, (Xpp3Dom) plugin.getConfiguration(), true);
        }

        final Xpp3Dom configuration = configuration();
        if (mergedConfig != null) {
            Set<String> supportedParams = null;
            // Filter out `test*` configurations
            for (Xpp3Dom child : mergedConfig.getChildren()) {
                if (child.getName().startsWith("test")) {
                    continue;
                }
                if (supportedParams == null) {
                    supportedParams = getMojoDescriptor(plugin, goal).getParameterMap().keySet();
                }
                if (supportedParams.contains(child.getName())) {
                    configuration.addChild(child);
                }
            }
        }

        for (Map.Entry<String, String> param : params.entrySet()) {
            final Xpp3Dom p = new Xpp3Dom(param.getKey());
            p.setValue(param.getValue());
            configuration.addChild(p);
        }

        return configuration;
    }

    /**
     * Check if the <code>currentExecutionId</code> matches the provided <code>executionId</code>.
     * <p>
     * This method will return <code>true</code> if
     * <ul>
     * <li>current execution id is undefined</li>
     * <li>execution id is undefined</li>
     * <li>both equals (ignoring case)</li>
     * </ul>
     *
     * @param currentExecutionId current execution id (if defined)
     * @param executionId execution id to test matching (if defined)
     * @return <code>true</code> if executions ids do match.
     */
    private static boolean matchesExecution(String currentExecutionId, String executionId) {
        if (currentExecutionId == null) {
            return true;
        }
        return executionId == null || currentExecutionId.equalsIgnoreCase(executionId);
    }

    private MojoDescriptor getMojoDescriptor(Plugin plugin, String goal) throws MojoExecutionException {
        try {
            return pluginManager.getMojoDescriptor(plugin, goal, pluginRepos, repoSession);
        } catch (Exception e) {
            throw new MojoExecutionException(
                    "Failed to obtain descriptor for Maven plugin " + plugin.getId() + " goal " + goal, e);
        }
    }

    /**
     * Orders plugin executions bound to the same lifecycle phase by their Maven {@link PluginExecution#getPriority()
     * priority}, preserving declaration order for equal priorities.
     */
    static void sortByPriority(List<PluginExec> executions) {
        executions.sort(Comparator.comparingInt(pe -> pe.execution.getPriority()));
    }

    static final class PluginExec {
        final Plugin plugin;
        final String prefix;
        final PluginExecution execution;

        PluginExec(Plugin plugin, String prefix, PluginExecution execution) {
            this.plugin = plugin;
            this.prefix = prefix;
            this.execution = execution;
        }

        String getPluginId() {
            return plugin.getId();
        }

        String getPrefix() {
            return prefix == null ? plugin.getId() : prefix;
        }

        String getExecutionId() {
            return execution == null ? null : execution.getId();
        }
    }
}
