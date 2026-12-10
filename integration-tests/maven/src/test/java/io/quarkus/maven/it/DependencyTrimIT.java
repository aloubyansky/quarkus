package io.quarkus.maven.it;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

import io.quarkus.maven.it.verifier.MavenProcessInvocationResult;
import io.quarkus.maven.it.verifier.RunningInvoker;

@DisableForNative
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public class DependencyTrimIT extends MojoTestBase {

    private File appDir;

    @BeforeAll
    void init() throws Exception {
        File libsDir = initProject("projects/tree-shake/libs", "projects/dependency-trim/libs");
        TreeShakeIT.installLibs(libsDir);
        appDir = initProject("projects/tree-shake/app", "projects/dependency-trim/app");
    }

    @Test
    void testDependencyTrim() throws Exception {
        RunningInvoker trimInvoker = new RunningInvoker(appDir, false);
        Properties props = new Properties();
        // the goal must not depend on the configured tree-shake mode
        props.setProperty("quarkus.package.jar.tree-shake.mode", "none");
        MavenProcessInvocationResult result = trimInvoker.execute(
                List.of("clean quarkus:dependency-trim"), Map.of(), props);
        assertThat(result.getProcess().waitFor()).isEqualTo(0);
        String log = trimInvoker.log();
        assertThat(log).containsIgnoringCase("BUILD SUCCESS");

        assertThat(log).contains("Dependency trim report for org.acme.treeshake:tree-shake-app:1.0-SNAPSHOT");
        // all classes of lib-e are unreachable, it comes in through lib-d
        assertThat(log).containsPattern("├─ org\\.acme\\.treeshake:lib-d:1\\.0-SNAPSHOT\\R.*"
                + "└─ org\\.acme\\.treeshake:lib-e:1\\.0-SNAPSHOT +EXCLUDE: no reachable classes \\(2 classes\\)");
        // lib-c, of which a single class is reachable, isn't a candidate
        assertThat(log).doesNotContain("org.acme.treeshake:lib-c:1.0-SNAPSHOT (");
        // nothing is packaged
        assertThat(new File(appDir, "target/quarkus-app")).doesNotExist();

        // modifying application.properties and re-running quarkus:dependency-trim without compile must pick up the change
        File appPropsFile = new File(appDir, "src/main/resources/application.properties");
        String originalProps = Files.readString(appPropsFile.toPath());
        try {
            Files.writeString(appPropsFile.toPath(),
                    originalProps + System.lineSeparator()
                            + "quarkus.package.jar.tree-shake.excluded-artifacts=org.acme.treeshake:lib-e"
                            + System.lineSeparator());
            RunningInvoker rerunInvoker = new RunningInvoker(appDir, false);
            MavenProcessInvocationResult rerunResult = rerunInvoker.execute(
                    List.of("quarkus:dependency-trim"), Map.of(), props);
            assertThat(rerunResult.getProcess().waitFor()).isEqualTo(0);
            String rerunLog = rerunInvoker.log();
            assertThat(rerunLog).containsIgnoringCase("BUILD SUCCESS");
            assertThat(rerunLog).doesNotContainPattern("org\\.acme\\.treeshake:lib-e:1\\.0-SNAPSHOT +EXCLUDE:");
        } finally {
            Files.writeString(appPropsFile.toPath(), originalProps);
        }
    }

    @Test
    void testDependencyTrimForMutableJar() throws Exception {
        RunningInvoker trimInvoker = new RunningInvoker(appDir, false);
        Properties props = new Properties();
        // tree shaking is never performed for a mutable-jar, the goal analyzes a fast-jar instead
        props.setProperty("quarkus.package.jar.type", "mutable-jar");
        MavenProcessInvocationResult result = trimInvoker.execute(
                List.of("clean quarkus:dependency-trim"), Map.of(), props);
        assertThat(result.getProcess().waitFor()).isEqualTo(0);
        String log = trimInvoker.log();
        assertThat(log).containsIgnoringCase("BUILD SUCCESS");
        assertThat(log).containsPattern("org\\.acme\\.treeshake:lib-e:1\\.0-SNAPSHOT +EXCLUDE: no reachable classes");
    }
}
