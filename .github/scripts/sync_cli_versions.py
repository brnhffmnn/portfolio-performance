#!/usr/bin/env python3
"""Synchronize headless CLI module versions with portfolio-app/pom.xml.

When upstream bumps portfolio-app/pom.xml (for example 0.90.1-SNAPSHOT -> 0.91.0
on a release commit, or 0.91.0 -> 0.91.1-SNAPSHOT on the next development commit),
our fork-only CLI modules must track the parent POM version and corresponding
OSGi/Tycho version (.qualifier for -SNAPSHOT, exact version for releases).
"""

from __future__ import annotations

import pathlib
import re
import sys
import xml.etree.ElementTree as ET


REPO_ROOT = pathlib.Path(__file__).resolve().parents[2]


def read_parent_maven_version(pom_path: pathlib.Path) -> str:
    tree = ET.parse(pom_path)
    root = tree.getroot()
    match = re.match(r"\{(.+)\}", root.tag)
    ns = f"{{{match.group(1)}}}" if match else ""
    version_el = root.find(f"{ns}version")
    if version_el is None or not version_el.text or not version_el.text.strip():
        raise RuntimeError(f"Could not find root <version> in {pom_path}")
    return version_el.text.strip()


def derive_versions(maven_version: str) -> tuple[str, str, str]:
    match = re.match(r"^(\d+\.\d+\.\d+)(?:-(.+))?$", maven_version)
    if not match:
        raise RuntimeError(f"Unsupported Maven version format: {maven_version!r}")
    base_version, suffix = match.group(1), match.group(2)
    if suffix is None:
        osgi_version = base_version
    elif suffix == "SNAPSHOT":
        osgi_version = f"{base_version}.qualifier"
    else:
        osgi_qualifier = re.sub(r"[^A-Za-z0-9_-]", "_", suffix)
        osgi_version = f"{base_version}.{osgi_qualifier}"
    return maven_version, osgi_version, base_version


def replace_once(path: pathlib.Path, pattern: str, replacement: str, flags: int = 0) -> bool:
    original = path.read_text(encoding="utf-8")
    updated, count = re.subn(pattern, replacement, original, count=1, flags=flags)
    if count != 1:
        raise RuntimeError(f"Expected 1 match for {pattern!r} in {path}, found {count}")
    if updated != original:
        path.write_text(updated, encoding="utf-8")
        return True
    return False


def sync_versions(repo_root: pathlib.Path = REPO_ROOT) -> list[str]:
    maven_version = read_parent_maven_version(repo_root / "portfolio-app" / "pom.xml")
    maven_version, osgi_version, base_version = derive_versions(maven_version)
    changed: list[str] = []

    parent_poms = [
        "name.abuchen.portfolio.cli/pom.xml",
        "name.abuchen.portfolio.cli.tests/pom.xml",
        "name.abuchen.portfolio.cli.feature/pom.xml",
        "portfolio-cli-product/pom.xml",
    ]
    for rel_path in parent_poms:
        full_path = repo_root / rel_path
        if replace_once(
            full_path,
            r"(<parent>.*?<artifactId>portfolio-app</artifactId>\s*<version>)([^<]+)(</version>)",
            rf"\g<1>{maven_version}\g<3>",
            flags=re.DOTALL,
        ):
            changed.append(rel_path)

    cli_manifest = "name.abuchen.portfolio.cli/META-INF/MANIFEST.MF"
    cli_manifest_changed = replace_once(
        repo_root / cli_manifest,
        r"(?m)^(Bundle-Version:\s*)([^\r\n]+)$",
        rf"\g<1>{osgi_version}",
    )
    cli_manifest_changed |= replace_once(
        repo_root / cli_manifest,
        r'(name\.abuchen\.portfolio;bundle-version=")([^"]+)(")',
        rf"\g<1>{base_version}\g<3>",
    )
    if cli_manifest_changed:
        changed.append(cli_manifest)

    cli_tests_manifest = "name.abuchen.portfolio.cli.tests/META-INF/MANIFEST.MF"
    if replace_once(
        repo_root / cli_tests_manifest,
        r"(?m)^(Bundle-Version:\s*)([^\r\n]+)$",
        rf"\g<1>{osgi_version}",
    ):
        changed.append(cli_tests_manifest)

    cli_feature = "name.abuchen.portfolio.cli.feature/feature.xml"
    if replace_once(
        repo_root / cli_feature,
        r'(<feature\b[^>]*\bversion=")([^"]+)(")',
        rf"\g<1>{osgi_version}\g<3>",
        flags=re.DOTALL,
    ):
        changed.append(cli_feature)

    cli_product = "portfolio-cli-product/name.abuchen.portfolio.cli.product"
    if replace_once(
        repo_root / cli_product,
        r'(<product\b[^>]*\bversion=")([^"]+)(")',
        rf"\g<1>{osgi_version}\g<3>",
        flags=re.DOTALL,
    ):
        changed.append(cli_product)

    cli_java = "name.abuchen.portfolio.cli/src/name/abuchen/portfolio/cli/PortfolioCli.java"
    cli_java_path = repo_root / cli_java
    if cli_java_path.exists():
        if replace_once(
            cli_java_path,
            r'(if \(pkg != null && pkg\.getImplementationVersion\(\) != null\)\s*return pkg\.getImplementationVersion\(\);\s*return ")([^"]+)(";)',
            rf"\g<1>{maven_version}\g<3>",
            flags=re.DOTALL,
        ):
            changed.append(cli_java)

    return changed


def main() -> int:
    repo_root = pathlib.Path(sys.argv[1]).resolve() if len(sys.argv) > 1 else REPO_ROOT
    maven_version = read_parent_maven_version(repo_root / "portfolio-app" / "pom.xml")
    changed = sync_versions(repo_root)
    if changed:
        print(f"Synchronized CLI module versions to {maven_version}:")
        for item in changed:
            print(f"  - {item}")
    else:
        print(f"CLI module versions already match {maven_version}.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
