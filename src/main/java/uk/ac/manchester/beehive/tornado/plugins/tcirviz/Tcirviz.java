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

package uk.ac.manchester.beehive.tornado.plugins.tcirviz;

import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiJavaFile;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiModifier;
import com.intellij.psi.PsiTypes;
import com.intellij.util.text.VersionComparatorUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import uk.ac.manchester.beehive.tornado.plugins.dynamic.run.TornadoToolchain;
import uk.ac.manchester.beehive.tornado.plugins.sdk.TornadoSdk;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * The tcirviz tool: where its jar is, which kernels it shows, and how it is run.
 * <p>
 * It is run with the project JDK's {@code java}, as {@code tornado --tcirviz} runs it, but without the
 * launcher: TornadoVM from Maven Central has none, and a launcher that is stopped would leave the
 * {@code java} it started behind.
 * </p>
 */
public final class Tcirviz {

    public static final String REPOSITORY_URL = "https://github.com/mikepapadim/tornadovm-tcirviz";
    /** The jar to use, as for {@code tornado --tcirviz}. */
    public static final String JAR_VARIABLE = "TCIRVIZ_JAR";
    /** A checkout of tcirviz, with the jar in {@code build}, as for {@code tornado --tcirviz}. */
    public static final String HOME_VARIABLE = "TCIRVIZ_HOME";

    private static final String JAR = "tcirviz.jar";
    private static final String MAIN_CLASS = "io.github.mikepapadim.tcirviz.TcIrViz";
    // "tcirviz: TC IR visualiser at http://127.0.0.1:7878/  (Ctrl+C to stop)"
    private static final Pattern URL = Pattern.compile("http://127\\.0\\.0\\.1:(\\d+)/");
    private static final Pattern RELEASE = Pattern.compile("\\d+\\.\\d+\\.\\d+");
    private static final Pattern BUNDLED_JAR = Pattern.compile("tcirviz-(\\d+\\.\\d+\\.\\d+)\\.jar");
    // tcirviz calls TC's internals, so with another TornadoVM than it was built for it fails to link
    private static final Pattern LINKAGE_ERROR = Pattern.compile("\\bjava\\.lang\\.(?:NoSuchMethodError|NoSuchFieldError"
            + "|NoClassDefFoundError|AbstractMethodError|IncompatibleClassChangeError|IllegalAccessError"
            + "|UnsupportedClassVersionError)\\b");

    private Tcirviz() {
    }

    /**
     * Finds the user's own jar, which is used instead of the plugin's, where {@code tornado --tcirviz}
     * does: {@code TCIRVIZ_JAR}, the SDK's {@code share/java/tcirviz}, then {@code TCIRVIZ_HOME/build}.
     *
     * @param sdkHome     the TornadoVM SDK, or {@code null} for TornadoVM from Maven Central
     * @param environment the environment variables
     */
    public static @Nullable Path installedJar(@Nullable Path sdkHome, @NotNull Map<String, String> environment) {
        List<Path> candidates = new ArrayList<>();
        String jar = environment.get(JAR_VARIABLE);
        if (jar != null && !jar.isBlank()) {
            candidates.add(Path.of(jar));
        }
        if (sdkHome != null) {
            candidates.add(sdkHome.resolve(Path.of("share", "java", "tcirviz", JAR)));
        }
        String home = environment.get(HOME_VARIABLE);
        if (home != null && !home.isBlank()) {
            candidates.add(Path.of(home, "build", JAR));
        }
        return candidates.stream().filter(Files::isRegularFile).findFirst().orElse(null);
    }

    /**
     * The jar in {@code directory}, where the plugin ships them, for the TornadoVM release
     * {@code version}. Each is named after the first release it is for, e.g. {@code tcirviz-8.3.1.jar}, and
     * is used up to the next one's: tcirviz follows TC's internals, which change between releases.
     *
     * @return {@code null} if the release is older than every jar's
     */
    static @Nullable Path bundledJar(@NotNull Path directory, @NotNull String version) {
        Matcher release = RELEASE.matcher(version);
        if (!release.find()) {
            return null;
        }
        Path best = null;
        String bestFrom = null;
        try (Stream<Path> files = Files.list(directory)) {
            for (Path file : files.toList()) {
                Matcher from = BUNDLED_JAR.matcher(file.getFileName().toString());
                if (from.matches() && VersionComparatorUtil.compare(from.group(1), release.group()) <= 0
                        && (bestFrom == null || VersionComparatorUtil.compare(from.group(1), bestFrom) > 0)) {
                    best = file;
                    bestFrom = from.group(1);
                }
            }
        } catch (IOException e) {
            return null;
        }
        return best;
    }

    /** The release in the name of an SDK's {@code tornado-api} jar, e.g. {@code 8.3.2} for a development build of it. */
    static @Nullable String release(@Nullable String apiJar) {
        Matcher release = apiJar == null ? null : RELEASE.matcher(Path.of(apiJar).getFileName().toString());
        return release != null && release.find() ? release.group() : null;
    }

    /**
     * Whether tcirviz lists {@code kernel}: it shows the {@code static void} methods of one class of the
     * file, the public top-level one or else the first. Must be called with read access.
     */
    public static boolean canShow(@NotNull PsiMethod kernel) {
        PsiClass owner = kernel.getContainingClass();
        PsiFile file = kernel.getContainingFile();
        if (owner == null || !(file instanceof PsiJavaFile javaFile) || !kernel.hasModifierProperty(PsiModifier.STATIC)
                || !PsiTypes.voidType().equals(kernel.getReturnType())) {
            return false;
        }
        PsiClass shown = null;
        for (PsiClass type : javaFile.getClasses()) {
            if (type.isInterface() || type.isEnum() || type.isRecord()) {
                continue;
            }
            if (type.hasModifierProperty(PsiModifier.PUBLIC)) {
                shown = type;
                break;
            }
            if (shown == null) {
                shown = type;
            }
        }
        return owner.equals(shown);
    }

    /**
     * The command that serves the page.
     *
     * @param tornadoJars TornadoVM's jars, with the TC compiler
     * @param jar         tcirviz's jar
     * @param source      the Java file to show
     * @param port        the port to listen on; tcirviz takes any free one if it is 0 or taken
     * @param classpath   the project's classes the file uses
     * @param sourcepath  the project's source folders
     */
    static @NotNull GeneralCommandLine command(@NotNull TornadoToolchain toolchain, @NotNull List<String> tornadoJars,
                                               @NotNull Path jar, @NotNull Path source, int port,
                                               @NotNull List<String> classpath, @NotNull List<String> sourcepath) {
        String jdkHome = String.valueOf(toolchain.jdkHome());
        GeneralCommandLine commandLine = new GeneralCommandLine();
        // The parent environment is added when the process starts, so it is copied here instead
        commandLine.withParentEnvironmentType(GeneralCommandLine.ParentEnvironmentType.NONE);
        commandLine.withEnvironment(TornadoSdk.childEnvironment());
        if (toolchain.sdk() != null) {
            toolchain.sdk().configureEnvironment(commandLine, jdkHome);
        } else {
            commandLine.getEnvironment().remove(TornadoSdk.HOME_VARIABLE);
            commandLine.getEnvironment().put("JAVA_HOME", jdkHome);
        }
        commandLine.setExePath(jdkHome + File.separator + "bin" + File.separator + (toolchain.isWindows() ? "java.exe" : "java"));
        List<String> toolClasspath = new ArrayList<>(tornadoJars);
        toolClasspath.add(jar.toString());
        commandLine.addParameters("--enable-preview", "--enable-native-access=ALL-UNNAMED",
                "-classpath", String.join(File.pathSeparator, toolClasspath), MAIN_CLASS,
                source.toString(), "--port", String.valueOf(port), "--no-open");
        if (!classpath.isEmpty()) {
            commandLine.addParameters("--classpath", String.join(File.pathSeparator, classpath));
        }
        if (!sourcepath.isEmpty()) {
            commandLine.addParameters("--sourcepath", String.join(File.pathSeparator, sourcepath));
        }
        return commandLine;
    }

    /** The page's address, once tcirviz has printed it, or {@code null}. */
    static @Nullable String url(@NotNull String output) {
        Matcher matcher = URL.matcher(output);
        return matcher.find() ? matcher.group() : null;
    }

    static int port(@NotNull String url) {
        Matcher matcher = URL.matcher(url);
        return matcher.find() ? Integer.parseInt(matcher.group(1)) : 0;
    }

    /** Whether tcirviz's error output says that it was built for another version of TornadoVM. */
    static boolean isVersionMismatch(@NotNull String errorOutput) {
        return LINKAGE_ERROR.matcher(errorOutput).find();
    }

    /**
     * JavaScript that selects the kernel {@code method} in the page: tcirviz opens a file on its first
     * kernel. It waits for the kernel list, and does nothing if the page has none.
     */
    public static @NotNull String selectKernelScript(@NotNull String method) {
        return """
                (function () {
                  var tries = 0;
                  var timer = setInterval(function () {
                    var list = document.querySelector('#kernel');
                    var named = function (value) { return value.split(' ')[0] === '%s'; };
                    var option = list && Array.from(list.options).find(function (o) { return named(o.value); });
                    if (option || ++tries > 100) clearInterval(timer);
                    if (option && !named(list.value)) {
                      list.value = option.value;
                      list.dispatchEvent(new Event('change'));
                    }
                  }, 100);
                })();""".formatted(method);
    }
}
