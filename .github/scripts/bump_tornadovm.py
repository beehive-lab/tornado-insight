#!/usr/bin/env python3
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
"""Bumps the TornadoVM release that TornadoInsight downloads from Maven Central.

Finds the newest release that every artifact the plugin downloads has on Maven Central, in
both the -jdk21 and the -jdk22plus build, and, if it is newer than MavenTornado.RELEASE,
writes it there and in the user documentation (README.md and the description in plugin.xml,
not its change notes, which record the past).

    bump_tornadovm.py [--dry-run] [--pretend-current RELEASE] [--repository URL] [--root DIR]
                      [--github-output FILE]

Prints the current and the latest release; with --github-output, also writes current=,
latest=, newer= and bumped=true|false to that file for the workflow. To test the bump while
there is no newer release, --pretend-current first writes an older release in the files, as
if the plugin downloaded it.
"""

import argparse
import re
import sys
import urllib.request
import xml.etree.ElementTree as ElementTree
from pathlib import Path

REPOSITORY = "https://repo1.maven.org/maven2"
GROUP_PATH = "io/github/beehive-lab"
# What MavenTornado downloads: tornado-api comes with tornado-runtime, and each driver is
# downloaded on the systems it runs on
ARTIFACTS = ["tornado-api", "tornado-runtime", "tornado-matrices",
             "tornado-drivers-opencl", "tornado-drivers-cuda", "tornado-drivers-metal"]
VARIANTS = ["jdk21", "jdk22plus"]

MAVEN_TORNADO = "src/main/java/uk/ac/manchester/beehive/tornado/plugins/sdk/MavenTornado.java"
README = "README.md"
PLUGIN_XML = "src/main/resources/META-INF/plugin.xml"

RELEASE_LINE = re.compile(r'(public static final String RELEASE = ")(\d+\.\d+\.\d+)(";)')
# "8.2.0-jdk21": a release build; "8.1.1-jdk21-dev" and others are not
VERSION = re.compile(r"^(\d+)\.(\d+)\.(\d+)-(jdk21|jdk22plus)$")


def parse_release(release):
    """'8.2.0' -> (8, 2, 0), for comparing releases."""
    return tuple(int(part) for part in release.split("."))


def versions_in_metadata(metadata_xml):
    """The <version> entries of a maven-metadata.xml."""
    root = ElementTree.fromstring(metadata_xml)
    return [version.text.strip() for version in root.iter("version") if version.text]


def complete_releases(versions):
    """The releases with both a -jdk21 and a -jdk22plus build among versions."""
    variants = {}
    for version in versions:
        match = VERSION.match(version)
        if match:
            release = ".".join(match.group(1, 2, 3))
            variants.setdefault(release, set()).add(match.group(4))
    return {release for release, found in variants.items() if found == set(VARIANTS)}


def latest_release(versions_by_artifact):
    """The newest release that every artifact has in both builds, or None."""
    common = None
    for artifact in ARTIFACTS:
        releases = complete_releases(versions_by_artifact.get(artifact, []))
        common = releases if common is None else common & releases
    return max(common, key=parse_release) if common else None


def fetch_versions(repository, artifact):
    url = f"{repository}/{GROUP_PATH}/{artifact}/maven-metadata.xml"
    request = urllib.request.Request(url, headers={"User-Agent": "tornado-insight-version-bump"})
    with urllib.request.urlopen(request, timeout=60) as response:
        return versions_in_metadata(response.read())


def current_release(root):
    match = RELEASE_LINE.search((root / MAVEN_TORNADO).read_text())
    if not match:
        raise SystemExit(f"No RELEASE constant in {MAVEN_TORNADO}")
    return match.group(2)


def replace_release(text, old, new):
    """text with the release old written as new, but not inside another version
    (e.g. 18.2.0 or 8.2.0.1)."""
    return re.sub(r"(?<![\d.])" + re.escape(old) + r"(?!\.?\d)", new, text)


def bump(root, old, new):
    """Writes the release new instead of old; returns the files it changed."""
    changed = []

    source = root / MAVEN_TORNADO
    text = source.read_text()
    source.write_text(RELEASE_LINE.sub(lambda m: m.group(1) + new + m.group(3), text, count=1))
    changed.append(MAVEN_TORNADO)

    readme = root / README
    text = readme.read_text()
    updated = replace_release(text, old, new)
    if updated != text:
        readme.write_text(updated)
        changed.append(README)

    # The description only: the change notes say which release each version of the plugin used
    plugin_xml = root / PLUGIN_XML
    text = plugin_xml.read_text()
    split = text.find("<change-notes>")
    head, tail = (text, "") if split < 0 else (text[:split], text[split:])
    updated = replace_release(head, old, new) + tail
    if updated != text:
        plugin_xml.write_text(updated)
        changed.append(PLUGIN_XML)
    return changed


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--repository", default=REPOSITORY, help="the Maven repository (default: Maven Central)")
    parser.add_argument("--root", default=".", type=Path, help="the plugin's repository (default: .)")
    parser.add_argument("--dry-run", action="store_true", help="only report the releases; change no file")
    parser.add_argument("--github-output", type=Path, help="where to write current=, latest=, newer= and bumped=")
    parser.add_argument("--pretend-current", metavar="RELEASE",
                        help="first write RELEASE in the files, as if the plugin downloaded it (to test the bump)")
    args = parser.parse_args(argv)

    current = current_release(args.root)
    if args.pretend_current:
        if args.dry_run:
            raise SystemExit("--pretend-current changes the files, so it cannot be a --dry-run")
        if not re.fullmatch(r"\d+\.\d+\.\d+", args.pretend_current):
            raise SystemExit(f"--pretend-current {args.pretend_current} is not a release such as 8.1.0")
        print(f"pretending the plugin downloads {args.pretend_current} instead of {current}")
        bump(args.root, current, args.pretend_current)
        current = args.pretend_current
    latest = latest_release({artifact: fetch_versions(args.repository, artifact) for artifact in ARTIFACTS})
    if latest is None:
        raise SystemExit("No release has every artifact in both builds on " + args.repository)
    newer = parse_release(latest) > parse_release(current)
    print(f"current {current}, latest on Maven Central {latest}: "
          + ("newer" if newer else "nothing to bump"))

    bumped = newer and not args.dry_run
    if bumped:
        for path in bump(args.root, current, latest):
            print("updated " + path)
    if args.github_output:
        with args.github_output.open("a") as output:
            output.write(f"current={current}\nlatest={latest}\nnewer={str(newer).lower()}\n"
                         f"bumped={str(bumped).lower()}\n")
    return 0


if __name__ == "__main__":
    sys.exit(main())
