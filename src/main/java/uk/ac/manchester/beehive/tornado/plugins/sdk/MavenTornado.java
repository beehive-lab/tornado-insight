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

package uk.ac.manchester.beehive.tornado.plugins.sdk;

import com.intellij.jarRepository.JarRepositoryManager;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.OrderRootType;
import com.intellij.openapi.roots.libraries.ui.OrderRoot;
import com.intellij.openapi.vfs.JarFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.idea.maven.utils.library.RepositoryLibraryProperties;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

/**
 * TornadoVM from Maven Central, used when {@code TORNADOVM_HOME} is not set. Its drivers bind
 * OpenCL, CUDA and Metal through {@code java.lang.foreign}, so the jars (the runtime, the
 * matrices, the drivers and their dependencies) are a complete TornadoVM that runs on the
 * plain classpath of a stock JDK.
 * <p>
 * The jars are downloaded with the IDE's Maven resolver, from the remote jar repositories of
 * the project (<i>Settings | Build | Remote Jar Repositories</i>, Maven Central by default),
 * into the local Maven repository, where they stay. Each artifact comes in a variant for
 * JDK 21, built with preview features, and one for JDK 22 and newer.
 * </p>
 */
public final class MavenTornado {

    public static final String GROUP_ID = "io.github.beehive-lab";
    /** The TornadoVM release the plugin downloads. */
    public static final String RELEASE = "8.2.0";
    /** The class that lists TornadoVM's devices, as {@code tornado --devices} does. */
    public static final String DEVICE_QUERY = "uk.ac.manchester.tornado.drivers.TornadoDeviceQuery";

    // The artifacts besides the drivers; tornado-api comes with tornado-runtime
    private static final List<String> ARTIFACTS = List.of("tornado-runtime", "tornado-matrices");
    // The jars of each version, once downloaded
    private static final Map<String, List<String>> RESOLVED = new ConcurrentHashMap<>();

    private MavenTornado() {
    }

    /** The version of the artifacts for a JDK, e.g. {@code 8.2.0-jdk22plus}. */
    public static @NotNull String version(int jdkFeature) {
        return RELEASE + (jdkFeature >= 22 ? "-jdk22plus" : "-jdk21");
    }

    /**
     * What the artifacts for a JDK require: the JDK 21 variant is built with preview features,
     * so it runs on JDK 21 only.
     */
    public static @NotNull TornadoJdkContract contract(int jdkFeature) {
        String source = "the " + version(jdkFeature) + " artifacts on Maven Central";
        return jdkFeature >= 22 ? new TornadoJdkContract(22, false, false, source)
                : new TornadoJdkContract(21, true, false, source);
    }

    /**
     * The backends worth trying on this OS, in TornadoVM's names, in its priority order: Metal
     * and OpenCL on macOS, CUDA and OpenCL elsewhere. A backend whose driver library is missing
     * fails TornadoVM as a whole, so the caller finds out which of them start.
     */
    public static @NotNull List<String> candidateBackends(boolean mac) {
        return mac ? List.of("opencl", "metal") : List.of("cuda", "opencl");
    }

    /** The artifact of a backend's driver, e.g. {@code tornado-drivers-opencl}. */
    static @NotNull String driver(@NotNull String backend) {
        return "tornado-drivers-" + backend;
    }

    /**
     * Downloads {@code version} of TornadoVM, with the drivers of {@code backends}, unless it is
     * in the local Maven repository already. Must not be called on the EDT.
     *
     * @return the jars, sorted
     * @throws IOException if an artifact could not be downloaded
     * @throws com.intellij.openapi.progress.ProcessCanceledException if the user cancels
     */
    public static @NotNull List<String> jars(@NotNull Project project, @NotNull String version,
                                             @NotNull List<String> backends, @NotNull ProgressIndicator indicator)
            throws IOException {
        String key = version + " " + backends;
        List<String> cached = RESOLVED.get(key);
        if (cached != null && cached.stream().allMatch(jar -> Files.isRegularFile(Path.of(jar)))) {
            return cached;
        }
        List<String> artifacts = new ArrayList<>(ARTIFACTS);
        backends.forEach(backend -> artifacts.add(driver(backend)));
        TreeSet<String> jars = new TreeSet<>();
        for (String artifact : artifacts) {
            indicator.checkCanceled();
            Collection<OrderRoot> roots = JarRepositoryManager.loadDependenciesSync(project,
                    new RepositoryLibraryProperties(GROUP_ID + ":" + artifact + ":" + version, true),
                    false, false, null, null, indicator);
            List<String> found = new ArrayList<>();
            for (OrderRoot root : roots) {
                String jar = root.getType() == OrderRootType.CLASSES ? localPath(root.getFile()) : null;
                if (jar != null) {
                    found.add(jar);
                }
            }
            if (!containsArtifact(found, artifact, version)) {
                throw new IOException(GROUP_ID + ":" + artifact + ":" + version + " could not be downloaded");
            }
            jars.addAll(found);
        }
        List<String> result = List.copyOf(jars);
        RESOLVED.put(key, result);
        return result;
    }

    /** Whether {@code jars} has the jar of {@code artifact} itself, not only its dependencies. */
    static boolean containsArtifact(@NotNull Collection<String> jars, @NotNull String artifact, @NotNull String version) {
        String name = artifact + "-" + version + ".jar";
        return jars.stream().anyMatch(jar -> Path.of(jar).getFileName().toString().equals(name));
    }

    // The path of a jar root ("jar://.../x.jar!/") or of a jar file
    private static @Nullable String localPath(@Nullable VirtualFile root) {
        if (root == null) {
            return null;
        }
        VirtualFile jar = JarFileSystem.getInstance().getVirtualFileForJar(root);
        VirtualFile file = jar != null ? jar : root;
        return file.isInLocalFileSystem() ? file.toNioPath().toString() : null;
    }
}
