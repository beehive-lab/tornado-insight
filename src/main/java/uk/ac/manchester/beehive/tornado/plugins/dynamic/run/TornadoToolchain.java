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
import com.intellij.execution.process.ProcessOutput;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.SystemInfo;
import com.intellij.openapi.util.io.FileUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import uk.ac.manchester.beehive.tornado.plugins.sdk.MavenTornado;
import uk.ac.manchester.beehive.tornado.plugins.sdk.TornadoJdkContract;
import uk.ac.manchester.beehive.tornado.plugins.sdk.TornadoSdk;
import uk.ac.manchester.beehive.tornado.plugins.util.MessageBundle;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * TornadoVM with the project JDK: checks that they work together, compiles generated programs
 * against TornadoVM and runs them. Shared by dynamic inspection and the verification of
 * transformed kernels, so both refuse the same JDKs and see the same jars.
 * <p>
 * TornadoVM is the SDK that {@code TORNADOVM_HOME} points at, if it is set, run with its
 * {@code tornado} launcher; otherwise it is downloaded from Maven Central (see
 * {@link MavenTornado}) and run with the project JDK's {@code java}. The latter must be
 * {@linkplain #prepare prepared} first: downloaded, and its backends tried.
 * </p>
 */
public final class TornadoToolchain {

    private static final Logger LOG = Logger.getInstance(TornadoToolchain.class);

    /**
     * How the project JDK fits TornadoVM's JDK contract.
     */
    public enum JdkFit {
        /** TornadoVM runs on the project JDK. */
        OK,
        /** The contract could not be read; {@link JdkCheck#failure()} says why. */
        UNKNOWN,
        /** The project JDK's version is not one TornadoVM runs on. */
        INCOMPATIBLE,
        /** The SDK ships its own Graal compiler, which clashes with a GraalVM JDK's. */
        GRAALVM
    }

    /**
     * @param fit      the verdict
     * @param contract TornadoVM's contract, or {@code null} if it could not be read
     * @param failure  why the contract could not be read, for {@link JdkFit#UNKNOWN}
     */
    public record JdkCheck(@NotNull JdkFit fit, @Nullable TornadoJdkContract contract, @Nullable String failure) {

        /** Why the project JDK cannot run TornadoVM, in a sentence for the user; {@code null} if it can. */
        public @Nullable String problem(@NotNull TornadoToolchain toolchain) {
            return switch (fit) {
                case OK -> null;
                case UNKNOWN -> "TornadoVM's JDK requirement could not be read: " + failure;
                case INCOMPATIBLE -> "TornadoVM at " + toolchain.describe() + " needs "
                        + Objects.requireNonNull(contract).requirement() + ", and the project JDK is JDK " + toolchain.jdkFeature();
                case GRAALVM -> "the project JDK at " + toolchain.jdkHome() + " is a GraalVM build, whose Graal "
                        + "compiler clashes with the one TornadoVM bundles; set a standard OpenJDK build, "
                        + Objects.requireNonNull(contract).requirement() + ", as the project JDK";
            };
        }
    }

    /**
     * TornadoVM from Maven Central, ready to run.
     *
     * @param jars     the jars, which compile and run the generated programs
     * @param backends the backends that start on this machine, in TornadoVM's names
     */
    public record Prepared(@NotNull List<String> jars, @NotNull List<String> backends) {
        public Prepared {
            jars = List.copyOf(jars);
            backends = List.copyOf(backends);
        }
    }

    // Maven Central's TornadoVM for each version and JDK, once prepared; kept until the IDE exits
    private static final Map<List<String>, Prepared> PREPARED = new ConcurrentHashMap<>();

    private final @Nullable TornadoSdk sdk;
    private final @Nullable Project project;
    private final @Nullable String jdkHome;
    private final int jdkFeature;
    private final boolean windows;
    private volatile @Nullable Prepared prepared;

    private TornadoToolchain(@Nullable TornadoSdk sdk, @Nullable Project project, @Nullable String jdkHome, int jdkFeature,
                             boolean windows, @Nullable Prepared prepared) {
        this.sdk = sdk;
        this.project = project;
        this.jdkHome = jdkHome;
        this.jdkFeature = jdkFeature;
        this.windows = windows;
        this.prepared = prepared;
    }

    /**
     * TornadoVM for {@code project}: the SDK that {@code TORNADOVM_HOME} points at, if it is
     * set to a TornadoVM SDK, otherwise the one on Maven Central (also when the variable points
     * at something else, which is reported elsewhere: see {@link TornadoSdk#isBroken()}).
     *
     * @param jdkHome    the project JDK's home
     * @param jdkFeature the project JDK's feature version
     */
    public static @NotNull TornadoToolchain forProject(@NotNull Project project, @Nullable String jdkHome, int jdkFeature) {
        return forProject(project, TornadoSdk.getInstance(), jdkHome, jdkFeature);
    }

    /** {@link #forProject(Project, String, int)} with {@code sdk} as the SDK of {@code TORNADOVM_HOME}. */
    static @NotNull TornadoToolchain forProject(@Nullable Project project, @NotNull TornadoSdk sdk, @Nullable String jdkHome,
                                                int jdkFeature) {
        return sdk.isUsed() ? forSdk(sdk, jdkHome, jdkFeature)
                : new TornadoToolchain(null, project, jdkHome, jdkFeature, SystemInfo.isWindows, null);
    }

    /** The SDK {@code sdk} with a JDK. */
    public static @NotNull TornadoToolchain forSdk(@NotNull TornadoSdk sdk, @Nullable String jdkHome, int jdkFeature) {
        return new TornadoToolchain(sdk, null, jdkHome, jdkFeature, sdk.isWindows(), null);
    }

    /** TornadoVM from Maven Central, already prepared, with a JDK; e.g. for tests. */
    public static @NotNull TornadoToolchain forMaven(@NotNull Prepared prepared, @NotNull String jdkHome, int jdkFeature,
                                                     boolean windows) {
        return new TornadoToolchain(null, null, jdkHome, jdkFeature, windows, prepared);
    }

    /** The SDK of {@code TORNADOVM_HOME}, or {@code null} for TornadoVM from Maven Central. */
    public @Nullable TornadoSdk sdk() {
        return sdk;
    }

    /** The project JDK's home, or {@code null} if it is not known. */
    public @Nullable String jdkHome() {
        return jdkHome;
    }

    /** The project JDK's feature version. */
    public int jdkFeature() {
        return jdkFeature;
    }

    public boolean isWindows() {
        return windows;
    }

    /**
     * Where TornadoVM comes from, for the user: {@code TORNADOVM_HOME}'s value, or e.g.
     * {@code Maven Central (8.2.0-jdk22plus)}.
     */
    public @NotNull String describe() {
        return sdk != null ? String.valueOf(sdk.homeValue()) : "Maven Central (" + MavenTornado.version(jdkFeature) + ")";
    }

    /** TornadoVM from Maven Central once {@linkplain #prepare prepared}, or {@code null}. */
    public @Nullable Prepared prepared() {
        return prepared;
    }

    /**
     * Checks the project JDK against TornadoVM's JDK contract. Only the feature version is
     * compared, and the vendor is ignored, except that a GraalVM JDK is refused when the SDK
     * ships its own Graal compiler: TornadoVM fails deep inside, or crashes, otherwise. From
     * Maven Central, TornadoVM comes in the variant for the project JDK.
     *
     * @throws com.intellij.openapi.progress.ProcessCanceledException if the user cancels
     */
    public @NotNull JdkCheck checkJdk(@NotNull ProgressIndicator indicator) {
        if (sdk == null) {
            return new JdkCheck(JdkFit.OK, MavenTornado.contract(jdkFeature), null);
        }
        TornadoSdk.JdkContractResult result = sdk.jdkContract(indicator, jdkHome, TornadoRunner.PROBE_TIMEOUT_MS);
        TornadoJdkContract contract = result.contract();
        if (contract == null) {
            return new JdkCheck(JdkFit.UNKNOWN, null, String.valueOf(result.failure()));
        }
        if (!contract.accepts(jdkFeature)) {
            return new JdkCheck(JdkFit.INCOMPATIBLE, contract, null);
        }
        if (contract.vendorsGraal() && isGraalVm(jdkHome)) {
            return new JdkCheck(JdkFit.GRAALVM, contract, null);
        }
        return new JdkCheck(JdkFit.OK, contract, null);
    }

    /**
     * Gets TornadoVM from Maven Central ready to run, once per version and JDK: downloads it,
     * unless it is in the local Maven repository, and finds out which of its backends start on
     * this machine, since one whose driver library is missing fails TornadoVM as a whole. Does
     * nothing for an SDK. Must not be called on the EDT.
     *
     * @return {@code null} when TornadoVM is ready, or why it is not, in a sentence for the user
     * @throws com.intellij.openapi.progress.ProcessCanceledException if the user cancels
     */
    public @Nullable String prepare(@NotNull ProgressIndicator indicator) {
        if (sdk != null || prepared != null) {
            return null;
        }
        if (jdkHome == null || project == null) {
            return "the project JDK has no home directory";
        }
        String version = MavenTornado.version(jdkFeature);
        List<String> key = List.of(version, jdkHome);
        Prepared cached = PREPARED.get(key);
        if (cached != null && cached.jars().stream().allMatch(jar -> Files.isRegularFile(Path.of(jar)))) {
            prepared = cached;
            return null;
        }
        List<String> candidates = MavenTornado.candidateBackends(SystemInfo.isMac);
        String text = indicator.getText();
        try {
            indicator.setText(MessageBundle.message("tornado.progress.download", version));
            List<String> jars;
            try {
                jars = MavenTornado.jars(project, version, candidates, indicator);
            } catch (IOException e) {
                LOG.warn("Could not download TornadoVM " + version, e);
                return MessageBundle.message("tornado.error.download", version, String.valueOf(e.getMessage()));
            }
            indicator.setText(MessageBundle.message("tornado.progress.backends"));
            List<String> backends = new ArrayList<>();
            List<String> failures = new ArrayList<>();
            for (String backend : candidates) {
                String failure = tryBackend(jars, backend, indicator);
                if (failure == null) {
                    backends.add(backend);
                } else {
                    failures.add(backend + ": " + failure);
                }
            }
            if (backends.isEmpty()) {
                return MessageBundle.message("tornado.error.noBackend", String.join(", ", candidates), String.join("; ", failures));
            }
            Prepared result = new Prepared(jars, backends);
            PREPARED.put(key, result);
            prepared = result;
            return null;
        } finally {
            indicator.setText(text);
        }
    }

    /**
     * TornadoVM's jars for a tool that needs no device, such as the TC compiler's: an SDK's, or those
     * from Maven Central, downloaded if needed, without {@linkplain #prepare trying} their backends.
     * Must not be called on the EDT.
     *
     * @throws IOException if TornadoVM could not be downloaded
     * @throws com.intellij.openapi.progress.ProcessCanceledException if the user cancels
     */
    public @NotNull List<String> downloadedClasspath(@NotNull ProgressIndicator indicator) throws IOException {
        if (sdk != null || prepared != null) {
            return classpath();
        }
        String version = MavenTornado.version(jdkFeature);
        String text = indicator.getText();
        try {
            indicator.setText(MessageBundle.message("tornado.progress.download", version));
            return MavenTornado.jars(Objects.requireNonNull(project), version, MavenTornado.candidateBackends(SystemInfo.isMac), indicator);
        } catch (IOException e) {
            throw new IOException(MessageBundle.message("tornado.error.download", version, String.valueOf(e.getMessage())), e);
        } finally {
            indicator.setText(text);
        }
    }

    // Lists the devices of one backend; null if it has some, otherwise why not
    private @Nullable String tryBackend(List<String> jars, String backend, ProgressIndicator indicator) {
        Path workDir = null;
        try {
            workDir = FileUtil.createTempDirectory("tornado-insight-backend", null, false).toPath();
            ProcessOutput output = Processes.run(TornadoRunner.javaCommand(String.valueOf(jdkHome), windows, List.of(backend),
                    List.of(), jars, MavenTornado.DEVICE_QUERY).withWorkDirectory(workDir.toFile()), indicator,
                    TornadoRunner.PROBE_TIMEOUT_MS);
            if (output.isTimeout()) {
                return "it did not list its devices within " + Processes.describeTimeout(TornadoRunner.PROBE_TIMEOUT_MS);
            }
            if (output.getExitCode() == 0 && output.getStdout().contains("Tornado device=")) {
                return null;
            }
            return output.getExitCode() == 0 ? "no device" : cause(output.getStderr().isBlank() ? output.getStdout() : output.getStderr());
        } catch (IOException | ExecutionException e) {
            return String.valueOf(e.getMessage());
        } finally {
            if (workDir != null) {
                FileUtil.delete(workDir.toFile());
            }
        }
    }

    /**
     * The line of a failed run that says why: the last {@code Caused by:} of the stack trace,
     * without its exception class, or else the first line.
     */
    static @NotNull String cause(@NotNull String output) {
        String cause = null;
        for (String line : output.lines().toList()) {
            String stripped = line.strip();
            if (stripped.startsWith("Caused by:")) {
                cause = stripped.substring("Caused by:".length()).strip();
            } else if (cause == null && !stripped.isEmpty() && !stripped.startsWith("at ")) {
                cause = stripped;
            }
        }
        if (cause == null) {
            return "it failed";
        }
        // "uk.ac...TornadoRuntimeException: [ERROR] CUDA driver library (libcuda) not found": without the class
        int colon = cause.indexOf(": ");
        String before = colon > 0 ? cause.substring(0, colon) : "";
        return before.contains(".") && !before.contains(" ") ? cause.substring(colon + 2) : cause;
    }

    /**
     * Whether the JDK at {@code home} is GraalVM (Community or Oracle), from the {@code release}
     * file in its home (see {@link TornadoJdkContract#isGraalVmRelease}).
     */
    public static boolean isGraalVm(@Nullable String home) {
        if (home == null || home.isEmpty()) {
            return false;
        }
        Path release = Path.of(home, "release");
        if (!Files.isRegularFile(release)) {
            return false;
        }
        try {
            return TornadoJdkContract.isGraalVmRelease(Files.readAllLines(release));
        } catch (IOException ignore) {
            // Cannot read it - assume a stock JDK rather than block the run.
        }
        return false;
    }

    /**
     * The jars of an SDK that are missing, as the "TornadoVM JARs Not Found" message names
     * them, or an empty string. TornadoVM from Maven Central has them once prepared.
     */
    public @NotNull String missingJars() {
        return sdk == null ? "" : JavacRunner.missingJars(sdk.apiJar(), sdk.matricesJar());
    }

    /**
     * What generated programs compile against: from an SDK, the jars they need first, then
     * every other jar of the SDK, so that imports of the libraries it ships (e.g. tornado-mlx)
     * resolve; from Maven Central, the jars it was prepared with.
     */
    public @NotNull List<String> classpath() {
        if (sdk == null) {
            return prepared == null ? List.of() : prepared.jars();
        }
        Set<String> classpath = new LinkedHashSet<>();
        for (String jar : new String[]{sdk.apiJar(), sdk.matricesJar()}) {
            if (jar != null) {
                classpath.add(jar);
            }
        }
        classpath.addAll(sdk.jars());
        return new ArrayList<>(classpath);
    }

    /**
     * Compiles {@code javaFiles} into {@code outputDir} with the project JDK (see {@link JavacRunner}).
     *
     * @throws com.intellij.openapi.progress.ProcessCanceledException if the user cancels
     */
    public @NotNull JavacRunner.Result compile(@NotNull List<String> javaFiles, @NotNull Path outputDir,
                                               @NotNull ProgressIndicator indicator) {
        return JavacRunner.run(JavacRunner.commandLine(String.valueOf(jdkHome), JavacRunner.release(jdkFeature),
                classpath(), outputDir, javaFiles, windows), indicator);
    }

    /** Runs TornadoVM in {@code workDir} (see {@link TornadoRunner}). */
    public @NotNull TornadoRunner runner(@NotNull Path workDir) {
        return new TornadoRunner(this, workDir);
    }
}
