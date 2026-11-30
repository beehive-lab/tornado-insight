#
# Copyright (c) 2026, APT Group, Department of Computer Science,
#  The University of Manchester.
#
#  Licensed under the Apache License, Version 2.0 (the "License");
#  you may not use this file except in compliance with the License.
#  You may obtain a copy of the License at
#
#  http://www.apache.org/licenses/LICENSE-2.0
#
#  Unless required by applicable law or agreed to in writing, software
#  distributed under the License is distributed on an "AS IS" BASIS,
#  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
#  See the License for the specific language governing permissions and
#  limitations under the License.
#
"""Tests of bump_tornadovm.py against a fake Maven repository on disk; no network.

    python3 -m unittest discover -s .github/scripts -p 'test_*.py'
"""

import contextlib
import io
import tempfile
import unittest
from pathlib import Path

import bump_tornadovm as bump

SOURCE = '''public final class MavenTornado {
    /** The TornadoVM release the plugin downloads. */
    public static final String RELEASE = "8.1.0";
}
'''
README = """Downloads TornadoVM 8.1.0 from Maven Central: `8.1.0-jdk21` for JDK 21,
`8.1.0-jdk22plus` for JDK 22 and newer. The Tile API needs TornadoVM 7.0.0; not 18.1.0 or 8.1.0.1.
"""
PLUGIN_XML = """<idea-plugin><description>TornadoVM 8.1.0 from Maven Central (<code>8.1.0-jdk21</code>)</description>
    <change-notes><![CDATA[<li>Downloads TornadoVM 8.1.0</li>]]></change-notes>
</idea-plugin>
"""


def metadata(*versions):
    entries = "".join(f"<version>{version}</version>" for version in versions)
    return f"<metadata><versioning><versions>{entries}</versions></versioning></metadata>"


def both(*releases):
    return [f"{release}-{variant}" for release in releases for variant in bump.VARIANTS]


class ReleasesTest(unittest.TestCase):

    def test_a_release_needs_both_builds_and_dev_builds_do_not_count(self):
        versions = both("8.1.0") + ["8.2.0-jdk22plus", "8.3.0-jdk21-dev", "8.3.0-jdk22plus-dev", "7.3.1"]
        self.assertEqual({"8.1.0"}, bump.complete_releases(versions))

    def test_the_latest_is_the_newest_every_artifact_has(self):
        versions = {artifact: both("8.1.0", "8.2.0", "8.10.0") for artifact in bump.ARTIFACTS}
        self.assertEqual("8.10.0", bump.latest_release(versions))
        # The Metal driver of 8.10.0 is not published yet
        versions["tornado-drivers-metal"] = both("8.1.0", "8.2.0")
        self.assertEqual("8.2.0", bump.latest_release(versions))
        versions["tornado-drivers-metal"] = []
        self.assertIsNone(bump.latest_release(versions))

    def test_metadata_versions_are_read(self):
        self.assertEqual(["8.1.0-jdk21", "8.2.0-jdk22plus"],
                         bump.versions_in_metadata(metadata("8.1.0-jdk21", "8.2.0-jdk22plus")))

    def test_only_the_release_itself_is_replaced(self):
        self.assertEqual("9.0.0 9.0.0-jdk21 9.0.0. 18.1.0 8.1.0.1 v8.1.00",
                         bump.replace_release("8.1.0 8.1.0-jdk21 8.1.0. 18.1.0 8.1.0.1 v8.1.00", "8.1.0", "9.0.0"))


class MainTest(unittest.TestCase):

    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        base = Path(self.temp.name)
        self.root = base / "plugin"
        for path, text in [(bump.MAVEN_TORNADO, SOURCE), (bump.README, README), (bump.PLUGIN_XML, PLUGIN_XML)]:
            (self.root / path).parent.mkdir(parents=True, exist_ok=True)
            (self.root / path).write_text(text)
        self.repository = base / "repository"
        self.output = base / "github-output"

    def publish(self, artifact, *versions):
        directory = self.repository / bump.GROUP_PATH / artifact
        directory.mkdir(parents=True, exist_ok=True)
        (directory / "maven-metadata.xml").write_text(metadata(*versions))

    def run_main(self, *extra):
        with contextlib.redirect_stdout(io.StringIO()) as printed:
            bump.main(["--root", str(self.root), "--repository", self.repository.as_uri(),
                       "--github-output", str(self.output), *extra])
        return printed.getvalue()

    def outputs(self):
        return dict(line.split("=", 1) for line in self.output.read_text().splitlines())

    def text(self, path):
        return (self.root / path).read_text()

    def test_a_newer_release_is_written_everywhere_but_the_change_notes(self):
        for artifact in bump.ARTIFACTS:
            self.publish(artifact, *both("8.1.0", "8.2.0"), "8.3.0-jdk21-dev")
        printed = self.run_main()

        self.assertIn("current 8.1.0, latest on Maven Central 8.2.0: newer", printed)
        self.assertEqual({"current": "8.1.0", "latest": "8.2.0", "newer": "true", "bumped": "true"}, self.outputs())
        self.assertIn('RELEASE = "8.2.0";', self.text(bump.MAVEN_TORNADO))
        self.assertEqual(README.replace("TornadoVM 8.1.0", "TornadoVM 8.2.0").replace("`8.1.0-", "`8.2.0-"),
                         self.text(bump.README))
        plugin_xml = self.text(bump.PLUGIN_XML)
        self.assertIn("TornadoVM 8.2.0 from Maven Central (<code>8.2.0-jdk21</code>)", plugin_xml)
        self.assertIn("<li>Downloads TornadoVM 8.1.0</li>", plugin_xml)

    def test_a_dry_run_changes_nothing(self):
        for artifact in bump.ARTIFACTS:
            self.publish(artifact, *both("8.1.0", "8.2.0"))
        self.run_main("--dry-run")
        self.assertEqual({"current": "8.1.0", "latest": "8.2.0", "newer": "true", "bumped": "false"}, self.outputs())
        self.assertEqual(SOURCE, self.text(bump.MAVEN_TORNADO))
        self.assertEqual(README, self.text(bump.README))

    def test_an_older_release_can_be_pretended_to_test_the_bump(self):
        (self.root / bump.MAVEN_TORNADO).write_text(SOURCE.replace("8.1.0", "8.2.0"))
        for artifact in bump.ARTIFACTS:
            self.publish(artifact, *both("8.1.0", "8.2.0"))
        printed = self.run_main("--pretend-current", "8.0.0")
        self.assertIn("current 8.0.0, latest on Maven Central 8.2.0: newer", printed)
        self.assertEqual("true", self.outputs()["bumped"])
        self.assertIn('RELEASE = "8.2.0";', self.text(bump.MAVEN_TORNADO))
        with self.assertRaises(SystemExit):
            self.run_main("--pretend-current", "latest")

    def test_nothing_happens_without_a_complete_newer_release(self):
        for artifact in bump.ARTIFACTS:
            self.publish(artifact, *both("8.0.0", "8.1.0"))
        self.publish("tornado-drivers-cuda", *both("8.0.0", "8.1.0"), "8.2.0-jdk22plus")
        printed = self.run_main()
        self.assertIn("nothing to bump", printed)
        self.assertEqual("false", self.outputs()["bumped"])
        self.assertEqual(SOURCE, self.text(bump.MAVEN_TORNADO))


if __name__ == "__main__":
    unittest.main()
