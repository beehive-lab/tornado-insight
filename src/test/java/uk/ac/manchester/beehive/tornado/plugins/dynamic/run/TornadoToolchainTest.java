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

import com.intellij.openapi.progress.util.ProgressIndicatorBase;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import uk.ac.manchester.beehive.tornado.plugins.sdk.MavenTornado;
import uk.ac.manchester.beehive.tornado.plugins.sdk.TornadoSdk;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * TornadoToolchain against a fake SDK (TornadoVM 7.3.1, JDK 22 or newer) and fake JDK homes.
 */
public class TornadoToolchainTest {

    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    private Path home;
    private TornadoSdk sdk;

    @Before
    public void createFakeSdk() throws IOException {
        home = temp.newFolder("tornadovm-7.3.1").toPath();
        Path jars = Files.createDirectories(home.resolve("share/java/tornado"));
        for (String jar : List.of("tornado-api-7.3.1.jar", "tornado-matrices-7.3.1.jar", "tornado-unittests-7.3.1.jar",
                "tornado-annotation-7.3.1.jar", "tornado-mlx-7.3.1.jar")) {
            Files.createFile(jars.resolve(jar));
        }
        Files.createDirectories(home.resolve("etc"));
        Files.writeString(home.resolve("etc/tornado.jdk"), "tornado.jdk.floor=22\ntornado.jdk.preview=false\n");
        sdk = TornadoSdk.forHome(home.toString(), false);
    }

    private String jdk(String name, String release) throws IOException {
        Path jdk = temp.newFolder(name).toPath();
        Files.writeString(jdk.resolve("release"), release);
        return jdk.toString();
    }

    @Test
    public void aStockJdkInTheContractRunsTheSdk() throws IOException {
        TornadoToolchain toolchain = TornadoToolchain.forSdk(sdk, jdk("temurin-25", "JAVA_VERSION=\"25\"\n"), 25);
        TornadoToolchain.JdkCheck check = toolchain.checkJdk(new ProgressIndicatorBase());
        assertEquals(TornadoToolchain.JdkFit.OK, check.fit());
        assertNull(check.problem(toolchain));
    }

    @Test
    public void anOlderJdkIsRefusedWithTheRequirement() throws IOException {
        TornadoToolchain toolchain = TornadoToolchain.forSdk(sdk, jdk("temurin-21", "JAVA_VERSION=\"21\"\n"), 21);
        TornadoToolchain.JdkCheck check = toolchain.checkJdk(new ProgressIndicatorBase());
        assertEquals(TornadoToolchain.JdkFit.INCOMPATIBLE, check.fit());
        assertEquals("TornadoVM at " + home + " needs JDK 22 or newer, and the project JDK is JDK 21",
                check.problem(toolchain));
    }

    @Test
    public void aGraalVmJdkIsRefused() throws IOException {
        String graal = jdk("graalvm-25", "JAVA_VERSION=\"25\"\nGRAALVM_VERSION=\"25.0.1\"\n");
        TornadoToolchain toolchain = TornadoToolchain.forSdk(sdk, graal, 25);
        TornadoToolchain.JdkCheck check = toolchain.checkJdk(new ProgressIndicatorBase());
        assertEquals(TornadoToolchain.JdkFit.GRAALVM, check.fit());
        assertTrue(check.problem(toolchain), check.problem(toolchain).startsWith("the project JDK at " + graal + " is a GraalVM build"));
    }

    @Test
    public void theClasspathHasTheNeededJarsFirstThenTheRestOfTheSdk() {
        Path jars = home.resolve("share/java/tornado");
        assertEquals(List.of(jars.resolve("tornado-api-7.3.1.jar").toString(),
                        jars.resolve("tornado-matrices-7.3.1.jar").toString(),
                        jars.resolve("tornado-annotation-7.3.1.jar").toString(),
                        jars.resolve("tornado-mlx-7.3.1.jar").toString(),
                        jars.resolve("tornado-unittests-7.3.1.jar").toString()),
                TornadoToolchain.forSdk(sdk, null, 25).classpath());
        assertEquals("", TornadoToolchain.forSdk(sdk, null, 25).missingJars());
    }

    @Test
    public void fromMavenCentralTheVariantForTheJdkIsUsed() throws IOException {
        TornadoToolchain.Prepared prepared = new TornadoToolchain.Prepared(List.of("/m2/tornado-api.jar", "/m2/tornado-runtime.jar"),
                List.of("opencl"));
        TornadoToolchain jdk25 = TornadoToolchain.forMaven(prepared, jdk("temurin-25", "JAVA_VERSION=\"25\"\n"), 25, false);
        TornadoToolchain.JdkCheck check = jdk25.checkJdk(new ProgressIndicatorBase());
        assertEquals(TornadoToolchain.JdkFit.OK, check.fit());
        assertEquals("JDK 22 or newer", check.contract().requirement());
        assertEquals("the " + MavenTornado.RELEASE + "-jdk22plus artifacts on Maven Central", check.contract().source());
        assertEquals("Maven Central (" + MavenTornado.RELEASE + "-jdk22plus)", jdk25.describe());
        assertNull(jdk25.sdk());
        // Prepared already: nothing to download
        assertNull(jdk25.prepare(new ProgressIndicatorBase()));
        assertEquals(prepared.jars(), jdk25.classpath());
        assertEquals("", jdk25.missingJars());

        TornadoToolchain jdk21 = TornadoToolchain.forMaven(prepared, jdk("temurin-21", "JAVA_VERSION=\"21\"\n"), 21, false);
        assertEquals("JDK 21 exactly (this build has preview features enabled)",
                jdk21.checkJdk(new ProgressIndicatorBase()).contract().requirement());
        assertEquals("Maven Central (" + MavenTornado.RELEASE + "-jdk21)", jdk21.describe());
    }

    @Test
    public void aGraalVmJdkRunsTornadoVmFromMavenCentral() throws IOException {
        // Its compiler is TornadoVM's own, not a Graal that would clash with the JDK's
        String graal = jdk("graalvm-25", "JAVA_VERSION=\"25\"\nGRAALVM_VERSION=\"25.0.1\"\n");
        TornadoToolchain toolchain = TornadoToolchain.forMaven(new TornadoToolchain.Prepared(List.of(), List.of("opencl")), graal, 25, false);
        assertEquals(TornadoToolchain.JdkFit.OK, toolchain.checkJdk(new ProgressIndicatorBase()).fit());
    }

    @Test
    public void tornadoVmComesFromTheSdkOnlyWhenTornadovmHomeIsAnSdk() throws IOException {
        assertEquals(sdk, TornadoToolchain.forProject(null, sdk, null, 25).sdk());
        // Not set, or set to something else: Maven Central
        assertNull(TornadoToolchain.forProject(null, TornadoSdk.forHome(null, false), null, 25).sdk());
        TornadoToolchain fallback = TornadoToolchain.forProject(null,
                TornadoSdk.forHome(temp.newFolder("not-an-sdk").toString(), false), null, 25);
        assertNull(fallback.sdk());
        assertEquals("Maven Central (" + MavenTornado.RELEASE + "-jdk22plus)", fallback.describe());
    }

    @Test
    public void theCauseOfAFailedBackendIsItsLastCausedBy() {
        // TornadoDeviceQuery with the CUDA backend on a machine without the NVIDIA driver
        String stderr = "Exception in thread \"main\" java.lang.ExceptionInInitializerError\n"
                + "\tat uk.ac.manchester.tornado.drivers.cuda.CUDABackendImpl.<init>(CUDABackendImpl.java:60)\n"
                + "Caused by: uk.ac.manchester.tornado.api.exceptions.TornadoRuntimeException: [ERROR] CUDA driver library (libcuda) not found\n"
                + "\tat uk.ac.manchester.tornado.drivers.cuda.CUDADriver.<clinit>(CUDADriver.java:74)\n"
                + "\t... 8 more\n";
        assertEquals("[ERROR] CUDA driver library (libcuda) not found", TornadoToolchain.cause(stderr));
        assertEquals("Error: Could not find or load main class X", TornadoToolchain.cause("\nError: Could not find or load main class X\n"));
        assertEquals("it failed", TornadoToolchain.cause(""));
    }
}
