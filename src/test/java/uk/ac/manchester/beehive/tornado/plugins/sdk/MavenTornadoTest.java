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

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * What MavenTornado downloads, without downloading it.
 */
public class MavenTornadoTest {

    @Test
    public void eachJdkGetsItsVariant() {
        assertEquals(MavenTornado.RELEASE + "-jdk21", MavenTornado.version(21));
        assertEquals(MavenTornado.RELEASE + "-jdk22plus", MavenTornado.version(22));
        assertEquals(MavenTornado.RELEASE + "-jdk22plus", MavenTornado.version(25));
    }

    @Test
    public void theJdk21VariantRunsOnJdk21Only() {
        TornadoJdkContract jdk21 = MavenTornado.contract(21);
        assertTrue(jdk21.accepts(21));
        assertFalse(jdk21.accepts(22));
        TornadoJdkContract jdk25 = MavenTornado.contract(25);
        assertTrue(jdk25.accepts(25));
        assertFalse(jdk25.accepts(21));
        assertFalse(jdk25.vendorsGraal());
    }

    @Test
    public void macOsTriesMetalAndOtherSystemsCuda() {
        assertEquals(List.of("opencl", "metal"), MavenTornado.candidateBackends(true));
        assertEquals(List.of("cuda", "opencl"), MavenTornado.candidateBackends(false));
        assertEquals("tornado-drivers-metal", MavenTornado.driver("metal"));
    }

    @Test
    public void anArtifactIsFoundByItsJarNotByItsDependencies() {
        List<String> jars = List.of("/m2/io/github/beehive-lab/tornado-api/8.2.0-jdk21/tornado-api-8.2.0-jdk21.jar",
                "/m2/io/github/beehive-lab/tornado-runtime/8.2.0-jdk21/tornado-runtime-8.2.0-jdk21.jar");
        assertTrue(MavenTornado.containsArtifact(jars, "tornado-runtime", "8.2.0-jdk21"));
        assertFalse(MavenTornado.containsArtifact(jars, "tornado-runtime", "8.2.0-jdk22plus"));
        assertFalse(MavenTornado.containsArtifact(jars, "tornado-drivers-opencl", "8.2.0-jdk21"));
    }
}
