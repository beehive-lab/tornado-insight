/*
 * Copyright (c) 2026, APT Group, Department of Computer Science,
 *  The University of Manchester.
 *
 *  Licensed under the Apache License, Version 2.0 (the "License");
 *  you may not use this file except in compliance with the License.
 *  You may obtain a copy of the License at
 *
 *  http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing, software
 *  distributed under the License is distributed on an "AS IS" BASIS,
 *  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *  See the License for the specific language governing permissions and
 *  limitations under the License.
 */

package uk.ac.manchester.beehive.tornado.plugins.dynamic.run;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.process.ProcessOutput;
import com.intellij.openapi.progress.ProgressIndicator;
import org.jetbrains.annotations.NotNull;
import uk.ac.manchester.beehive.tornado.plugins.sdk.MavenTornado;
import uk.ac.manchester.beehive.tornado.plugins.sdk.TornadoSdk;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Runs TornadoVM with the project JDK: an SDK with its {@code tornado} launcher, or TornadoVM
 * from Maven Central with {@code java}, the flags the launcher would add and the backends that
 * start on this machine. Every process runs in {@code workDir}, which should be empty: the
 * launcher puts its working directory on the module path, so stray jars there break the boot
 * layer.
 */
public final class TornadoRunner {

    /** Upper bound for running one harness on TornadoVM. */
    public static final int RUN_TIMEOUT_MS = 5 * 60 * 1000;
    /** Upper bound for 'tornado --version' and 'tornado --device'. */
    public static final int PROBE_TIMEOUT_MS = 60 * 1000;

    private final TornadoToolchain toolchain;
    private final Path workDir;

    TornadoRunner(@NotNull TornadoToolchain toolchain, @NotNull Path workDir) {
        this.toolchain = toolchain;
        this.workDir = workDir;
    }

    /**
     * The command that lists the devices, used to check that TornadoVM works at all.
     */
    public @NotNull GeneralCommandLine deviceCheckCommand() {
        return toolchain.sdk() != null ? launcher("--device") : java(List.of(), List.of(), MavenTornado.DEVICE_QUERY);
    }

    /**
     * The command that runs a harness jar and prints the generated kernel.
     */
    public @NotNull GeneralCommandLine runCommand(@NotNull Path jar) throws IOException {
        return toolchain.sdk() != null ? launcher("--printKernel", "-jar", jar.toString())
                : java(List.of("-Dtornado.printKernel=True"), List.of(jar.toString()), JarPacker.mainClass(jar));
    }

    /**
     * The command that runs a harness jar with program arguments.
     */
    public @NotNull GeneralCommandLine runCommand(@NotNull Path jar, @NotNull String... programArguments) throws IOException {
        if (toolchain.sdk() == null) {
            return java(List.of(), List.of(jar.toString()), JarPacker.mainClass(jar), programArguments);
        }
        String[] args = new String[programArguments.length + 2];
        args[0] = "-jar";
        args[1] = jar.toString();
        System.arraycopy(programArguments, 0, args, 2, programArguments.length);
        return launcher(args);
    }

    private GeneralCommandLine launcher(String... args) {
        GeneralCommandLine commandLine = toolchain.sdk().launcherCommand(toolchain.jdkHome(), args);
        commandLine.setWorkDirectory(workDir.toFile());
        return commandLine;
    }

    // TornadoVM from Maven Central, which must be prepared, with classpath before its own jars
    private GeneralCommandLine java(List<String> options, List<String> classpath, String mainClass, String... args) {
        TornadoToolchain.Prepared prepared = toolchain.prepared();
        if (prepared == null) {
            throw new IllegalStateException("TornadoVM from Maven Central has not been prepared");
        }
        List<String> fullClasspath = new ArrayList<>(classpath);
        fullClasspath.addAll(prepared.jars());
        GeneralCommandLine commandLine = javaCommand(String.valueOf(toolchain.jdkHome()), toolchain.isWindows(),
                prepared.backends(), options, fullClasspath, mainClass, args);
        commandLine.setWorkDirectory(workDir.toFile());
        return commandLine;
    }

    /**
     * A {@code java} command of the JDK at {@code jdkHome} that runs {@code mainClass} on
     * TornadoVM from Maven Central, with the flags it needs: preview features (which the
     * {@code -jdk21} jars and the generated programs use), native access for its drivers, and
     * {@code backends} as the only ones it starts. Its environment is the user's, without
     * {@code TORNADOVM_HOME}, so that TornadoVM keeps its settings in {@code ~/.tornadovm} instead
     * of an SDK, and without the API keys (see {@link TornadoSdk#childEnvironment}).
     */
    public static @NotNull GeneralCommandLine javaCommand(@NotNull String jdkHome, boolean windows, @NotNull List<String> backends,
                                                          @NotNull List<String> options, @NotNull List<String> classpath,
                                                          @NotNull String mainClass, @NotNull String... args) {
        GeneralCommandLine commandLine = new GeneralCommandLine();
        // The parent environment is added when the process starts, so it is copied here instead
        commandLine.withParentEnvironmentType(GeneralCommandLine.ParentEnvironmentType.NONE);
        Map<String, String> environment = TornadoSdk.childEnvironment();
        environment.remove(TornadoSdk.HOME_VARIABLE);
        environment.put("JAVA_HOME", jdkHome);
        commandLine.withEnvironment(environment);
        commandLine.setExePath(jdkHome + File.separator + "bin" + File.separator + (windows ? "java.exe" : "java"));
        commandLine.addParameters("--enable-preview", "--enable-native-access=ALL-UNNAMED",
                "-Dtornado.enabled.backends=" + String.join(",", backends));
        commandLine.addParameters(options);
        commandLine.addParameters("-classpath", String.join(File.pathSeparator, classpath), mainClass);
        commandLine.addParameters(args);
        return commandLine;
    }

    /**
     * Runs {@code commandLine} (see {@link Processes#run}).
     */
    public static @NotNull ProcessOutput run(@NotNull GeneralCommandLine commandLine, @NotNull ProgressIndicator indicator,
                                             int timeoutMs) throws ExecutionException {
        return Processes.run(commandLine, indicator, timeoutMs);
    }
}
