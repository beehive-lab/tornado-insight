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
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import uk.ac.manchester.beehive.tornado.plugins.dynamic.run.TornadoToolchain;
import uk.ac.manchester.beehive.tornado.plugins.sdk.MavenTornado;
import uk.ac.manchester.beehive.tornado.plugins.sdk.TornadoSdk;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.jar.JarFile;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Where the tcirviz jar is found, how it is run and what its output means, against fake directories.
 */
public class TcirvizTest {

    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    private Path jar(String path) throws IOException {
        Path jar = temp.getRoot().toPath().resolve(path);
        Files.createDirectories(jar.getParent());
        return Files.createFile(jar);
    }

    @Test
    public void jarIsFoundWhereTheLauncherFindsIt() throws IOException {
        Path sdk = temp.getRoot().toPath().resolve("sdk");
        Path checkout = temp.getRoot().toPath().resolve("checkout");
        Map<String, String> home = Map.of("TCIRVIZ_HOME", checkout.toString());
        assertNull(Tcirviz.installedJar(sdk, home));
        assertNull(Tcirviz.installedJar(null, Map.of("TCIRVIZ_JAR", "", "TCIRVIZ_HOME", "")));

        Path built = jar("checkout/build/tcirviz.jar");
        assertEquals(built, Tcirviz.installedJar(sdk, home));
        assertEquals("without an SDK", built, Tcirviz.installedJar(null, home));

        Path installed = jar("sdk/share/java/tcirviz/tcirviz.jar");
        assertEquals(installed, Tcirviz.installedJar(sdk, home));
        assertEquals("a missing TCIRVIZ_JAR is skipped", installed,
                Tcirviz.installedJar(sdk, Map.of("TCIRVIZ_JAR", temp.getRoot() + "/none.jar")));

        Path named = jar("mine.jar");
        assertEquals(named, Tcirviz.installedJar(sdk, Map.of("TCIRVIZ_JAR", named.toString(), "TCIRVIZ_HOME", checkout.toString())));
    }

    @Test
    public void bundledJarIsTheOneForTheRelease() throws IOException {
        Path directory = temp.getRoot().toPath().resolve("tcirviz");
        assertNull("no directory", Tcirviz.bundledJar(directory, "8.3.1"));
        Path first = jar("tcirviz/tcirviz-8.1.0.jar");
        Path second = jar("tcirviz/tcirviz-8.3.1.jar");
        jar("tcirviz/readme.txt");

        assertNull("older than every jar", Tcirviz.bundledJar(directory, "8.0.0"));
        assertEquals(first, Tcirviz.bundledJar(directory, "8.1.0"));
        assertEquals(first, Tcirviz.bundledJar(directory, "8.3.0"));
        assertEquals(second, Tcirviz.bundledJar(directory, "8.3.1"));
        assertEquals("numbers, not text", second, Tcirviz.bundledJar(directory, "8.10.0"));
    }

    @Test
    public void releaseOfAnSdk() {
        assertEquals("8.3.1", Tcirviz.release("/sdk-7.0.0/share/java/tornado/tornado-api-8.3.1.jar"));
        assertEquals("8.3.2", Tcirviz.release("tornado-api-8.3.2-jdk22plus-dev.jar"));
        assertNull(Tcirviz.release("tornado-api.jar"));
        assertNull(Tcirviz.release(null));
    }

    /** What the build puts in the plugin: a jar for the TornadoVM the plugin downloads, with tcirviz's license. */
    @Test
    public void thePluginShipsAJarForTheTornadoVmItDownloads() throws IOException {
        Path jar = Tcirviz.bundledJar(Path.of("build", "tcirviz", "jars"), MavenTornado.RELEASE);
        assertTrue("no tcirviz jar for " + MavenTornado.RELEASE, jar != null);
        try (JarFile contents = new JarFile(jar.toFile())) {
            for (String entry : List.of("io/github/mikepapadim/tcirviz/TcIrViz.class", "tcirviz/web/index.html",
                    "META-INF/LICENSE", "META-INF/NOTICE")) {
                assertTrue(entry, contents.getEntry(entry) != null);
            }
        }
    }

    @Test
    public void commandWithMavenCentral() {
        TornadoToolchain toolchain = TornadoToolchain.forMaven(
                new TornadoToolchain.Prepared(List.of(), List.of()), "/opt/jdk-25", 25, false);
        GeneralCommandLine command = Tcirviz.command(toolchain, List.of("/m2/tornado-api.jar", "/m2/tc-runtime.jar"),
                Path.of("tcirviz.jar"), Path.of("Kernels.java"), 7878, List.of("/app/classes", "/app/lib.jar"), List.of("/app/src"));

        assertEquals("/opt/jdk-25" + File.separator + "bin" + File.separator + "java", command.getExePath());
        assertEquals(List.of("--enable-preview", "--enable-native-access=ALL-UNNAMED",
                        "-classpath", String.join(File.pathSeparator, "/m2/tornado-api.jar", "/m2/tc-runtime.jar", "tcirviz.jar"),
                        "io.github.mikepapadim.tcirviz.TcIrViz", "Kernels.java", "--port", "7878", "--no-open",
                        "--classpath", String.join(File.pathSeparator, "/app/classes", "/app/lib.jar"), "--sourcepath", "/app/src"),
                command.getParametersList().getList());
        assertEquals("/opt/jdk-25", command.getEnvironment().get("JAVA_HOME"));
        assertFalse(command.getEnvironment().containsKey("TORNADOVM_HOME"));
        TornadoSdk.SECRET_VARIABLES.forEach(secret -> assertFalse(command.getEnvironment().containsKey(secret)));
    }

    @Test
    public void commandWithAnSdk() {
        String home = temp.getRoot().toString();
        TornadoToolchain toolchain = TornadoToolchain.forSdk(TornadoSdk.forHome(home, true), "C:\\jdk-25", 25);
        GeneralCommandLine command = Tcirviz.command(toolchain, List.of("api.jar"), Path.of("tcirviz.jar"),
                Path.of("Kernels.java"), 0, List.of(), List.of());

        assertEquals("C:\\jdk-25" + File.separator + "bin" + File.separator + "java.exe", command.getExePath());
        assertEquals(home, command.getEnvironment().get("TORNADOVM_HOME"));
        List<String> parameters = command.getParametersList().getList();
        assertEquals(List.of("Kernels.java", "--port", "0", "--no-open"), parameters.subList(parameters.size() - 4, parameters.size()));
    }

    @Test
    public void addressIsReadFromTheOutput() {
        String url = Tcirviz.url("tcirviz: TC IR visualiser at http://127.0.0.1:56248/  (Ctrl+C to stop)\n");
        assertEquals("http://127.0.0.1:56248/", url);
        assertEquals(56248, Tcirviz.port(url));
        assertNull("a part of the line", Tcirviz.url("tcirviz: TC IR visualiser at http://127.0.0.1:562"));
    }

    @Test
    public void versionMismatchIsRecognised() {
        // tcirviz built for TornadoVM 8.2.0, run with 8.3.1
        assertTrue(Tcirviz.isVersionMismatch("Exception in thread \"tcirviz-warm-up\" java.lang.NoSuchMethodError: "
                + "'int uk.ac.manchester.tornado.tc.ir.target.TargetCaps.arrayHeaderBytes()'"));
        // built for JDK 22, run with JDK 21
        assertTrue(Tcirviz.isVersionMismatch("Error: LinkageError occurred while loading main class\n"
                + "\tjava.lang.UnsupportedClassVersionError: TcIrViz has been compiled by a more recent version"));
        assertFalse(Tcirviz.isVersionMismatch("Note: uses preview features of Java SE 21."));
        assertFalse(Tcirviz.isVersionMismatch("Exception in thread \"main\" java.lang.IllegalStateException: no kernel"));
    }
}
