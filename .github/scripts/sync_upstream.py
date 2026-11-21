#!/usr/bin/env python3
"""Sync this fork with upstream and copy newly introduced upstream release tags.

When upstream introduces one or more new release tags after the fork point where
the headless CLI was added:
  1. Each new upstream tag commit is merged into the fork branch in ancestry order.
  2. Fork-only CLI module versions are synchronized with portfolio-app/pom.xml.
  3. An annotated tag with the same name is created on the merged fork commit so
     the tag contains both the exact upstream release and the headless CLI.
  4. Any remaining commits on upstream's default branch are merged into the fork.
  5. Updated branch and newly created tags are pushed atomically to origin.
"""

from __future__ import annotations

import argparse
import json
import os
import pathlib
import re
import subprocess
import sys

sys.dont_write_bytecode = True
SCRIPT_DIR = pathlib.Path(__file__).resolve().parent
sys.path.insert(0, str(SCRIPT_DIR))
import sync_cli_versions  # noqa: E402


RELEASE_TAG_RE = re.compile(r"^v?(\d+)\.(\d+)\.(\d+)(?:-(.+))?$")


def run_git(
    *args: str,
    cwd: pathlib.Path,
    check: bool = True,
    capture: bool = True,
) -> subprocess.CompletedProcess[str]:
    return subprocess.run(
        ["git", *args],
        cwd=cwd,
        check=check,
        text=True,
        stdout=subprocess.PIPE if capture else None,
        stderr=subprocess.PIPE if capture else None,
    )


def is_ancestor(ancestor: str, descendant: str, cwd: pathlib.Path) -> bool:
    result = run_git("merge-base", "--is-ancestor", ancestor, descendant, cwd=cwd, check=False)
    return result.returncode == 0


def version_sort_key(tag: str) -> tuple[int, int, int, int, str]:
    match = RELEASE_TAG_RE.match(tag)
    if not match:
        return (0, 0, 0, 0, tag)
    major, minor, patch = int(match.group(1)), int(match.group(2)), int(match.group(3))
    prerelease = match.group(4)
    # Pre-releases sort before the final release of the same major.minor.patch.
    is_final = 1 if prerelease is None else 0
    return (major, minor, patch, is_final, prerelease or "")


def write_github_output(path: str | None, values: dict[str, str]) -> None:
    if not path:
        return
    with open(path, "a", encoding="utf-8") as fh:
        for key, value in values.items():
            fh.write(f"{key}={value}\n")


def write_step_summary(path: str | None, lines: list[str]) -> None:
    if not path:
        return
    with open(path, "a", encoding="utf-8") as fh:
        fh.write("\n".join(lines) + "\n")


def resolve_fork_base(cwd: pathlib.Path) -> str:
    commits = [
        line.strip()
        for line in run_git(
            "log",
            "--first-parent",
            "--diff-filter=A",
            "--format=%H",
            "--",
            "name.abuchen.portfolio.cli/pom.xml",
            cwd=cwd,
        ).stdout.splitlines()
        if line.strip()
    ]
    if not commits:
        raise RuntimeError(
            "Could not find the commit introducing name.abuchen.portfolio.cli/pom.xml. "
            "Ensure checkout uses fetch-depth: 0."
        )
    cli_intro = commits[-1]
    parent = run_git("rev-parse", f"{cli_intro}^1", cwd=cwd, check=False)
    if parent.returncode != 0 or not parent.stdout.strip():
        raise RuntimeError(
            f"Could not resolve parent of CLI introduction commit {cli_intro}. "
            "Ensure checkout uses fetch-depth: 0."
        )
    return parent.stdout.strip()


def clear_upstream_tag_refs(cwd: pathlib.Path) -> None:
    refs = run_git("for-each-ref", "--format=%(refname)", "refs/upstream-tags", cwd=cwd).stdout.splitlines()
    for ref in refs:
        if ref.strip():
            run_git("update-ref", "-d", ref.strip(), cwd=cwd)


def find_new_upstream_tags(
    cwd: pathlib.Path,
    fork_base: str,
    upstream_branch: str,
) -> list[tuple[str, str]]:
    rev_list = run_git(
        "rev-list",
        "--reverse",
        f"{fork_base}..refs/remotes/upstream/{upstream_branch}",
        cwd=cwd,
    ).stdout.splitlines()
    post_fork_index = {sha.strip(): idx for idx, sha in enumerate(rev_list) if sha.strip()}
    if not post_fork_index:
        return []

    upstream_tag_refs = run_git(
        "for-each-ref",
        "--format=%(refname)",
        "refs/upstream-tags",
        cwd=cwd,
    ).stdout.splitlines()

    candidates: list[tuple[int, tuple[int, int, int, int, str], str, str]] = []
    for ref in upstream_tag_refs:
        ref = ref.strip()
        if not ref.startswith("refs/upstream-tags/"):
            continue
        tag = ref.removeprefix("refs/upstream-tags/")
        if tag.startswith("rest-api-"):
            continue
        if not RELEASE_TAG_RE.match(tag):
            continue

        # Skip tags that already exist in this fork.
        existing = run_git("rev-parse", "-q", "--verify", f"refs/tags/{tag}", cwd=cwd, check=False)
        if existing.returncode == 0:
            continue

        peeled = run_git("rev-parse", "-q", "--verify", f"{ref}^{{commit}}", cwd=cwd, check=False)
        if peeled.returncode != 0:
            continue
        tag_commit = peeled.stdout.strip()
        if tag_commit not in post_fork_index:
            continue

        candidates.append((post_fork_index[tag_commit], version_sort_key(tag), tag, tag_commit))

    candidates.sort(key=lambda item: (item[0], item[1], item[2]))
    return [(tag, commit) for _, _, tag, commit in candidates]


def merge_and_sync_versions(
    cwd: pathlib.Path,
    commit_ref: str,
    message: str,
    summary_path: str | None,
) -> tuple[bool, list[str]]:
    if is_ancestor(commit_ref, "HEAD", cwd):
        return False, []

    merge = run_git("merge", "--no-commit", "--no-ff", commit_ref, cwd=cwd, check=False)
    if merge.returncode != 0:
        conflicts = [
            line.strip()
            for line in run_git("diff", "--name-only", "--diff-filter=U", cwd=cwd, check=False).stdout.splitlines()
            if line.strip()
        ]
        run_git("merge", "--abort", cwd=cwd, check=False)
        conflict_list = "\n".join(f"- `{path}`" for path in conflicts) or "- (see git merge output)"
        write_step_summary(
            summary_path,
            [
                "### Upstream Sync Failed (Merge Conflict)",
                f"Failed to merge `{commit_ref}` cleanly. Conflicting files:",
                conflict_list,
            ],
        )
        sys.stderr.write(f"Merge conflict while merging {commit_ref}:\n{merge.stdout}\n{merge.stderr}\n")
        if conflicts:
            sys.stderr.write("Conflicting files:\n" + "\n".join(f"  - {p}" for p in conflicts) + "\n")
        raise SystemExit(1)

    changed_version_files = sync_cli_versions.sync_versions(cwd)
    if changed_version_files:
        run_git("add", "--", *changed_version_files, cwd=cwd)

    run_git("commit", "-m", message, cwd=cwd)
    return True, changed_version_files


def main() -> int:
    parser = argparse.ArgumentParser(description="Sync fork from upstream and copy new upstream release tags.")
    parser.add_argument("--repo-dir", default=".", help="Path to local git repository checkout")
    parser.add_argument("--upstream-url", required=True, help="Upstream git remote URL")
    parser.add_argument("--upstream-repo", required=True, help="Upstream owner/repo label")
    parser.add_argument("--upstream-branch", default="master", help="Upstream default branch")
    parser.add_argument("--target-branch", default="master", help="Fork target branch")
    parser.add_argument("--dry-run", action="store_true", help="Run merge/tag locally without pushing")
    parser.add_argument(
        "--using-custom-token",
        action="store_true",
        help="True when a PAT/App token (not default GITHUB_TOKEN) is used for pushes",
    )
    parser.add_argument("--github-output", default=os.environ.get("GITHUB_OUTPUT"))
    parser.add_argument("--github-step-summary", default=os.environ.get("GITHUB_STEP_SUMMARY"))
    args = parser.parse_args()

    cwd = pathlib.Path(args.repo_dir).resolve()
    initial_head = run_git("rev-parse", "HEAD", cwd=cwd).stdout.strip()

    # Configure upstream remote idempotently.
    existing_remote = run_git("remote", "get-url", "upstream", cwd=cwd, check=False)
    if existing_remote.returncode == 0:
        run_git("remote", "set-url", "upstream", args.upstream_url, cwd=cwd)
    else:
        run_git("remote", "add", "upstream", args.upstream_url, cwd=cwd)

    clear_upstream_tag_refs(cwd)
    run_git(
        "fetch",
        "--no-tags",
        "upstream",
        f"+refs/heads/{args.upstream_branch}:refs/remotes/upstream/{args.upstream_branch}",
        cwd=cwd,
    )
    run_git(
        "fetch",
        "--no-tags",
        "upstream",
        "+refs/tags/*:refs/upstream-tags/*",
        cwd=cwd,
    )

    fork_base = resolve_fork_base(cwd)
    new_tags = find_new_upstream_tags(cwd, fork_base, args.upstream_branch)

    print(f"Fork base commit: {fork_base[:12]}")
    print(f"Discovered {len(new_tags)} new upstream release tag(s): {[t for t, _ in new_tags]}")

    created_tags: list[str] = []
    version_syncs: list[str] = []

    for tag, tag_commit in new_tags:
        merged, synced_files = merge_and_sync_versions(
            cwd=cwd,
            commit_ref=tag_commit,
            message=f"Merge upstream tag '{tag}' from {args.upstream_repo} into {args.target_branch}",
            summary_path=args.github_step_summary,
        )
        if synced_files:
            pom_ver = sync_cli_versions.read_parent_maven_version(cwd / "portfolio-app" / "pom.xml")
            version_syncs.append(f"{tag} -> {pom_ver}")
        print(f"Creating fork tag '{tag}' at {run_git('rev-parse', '--short', 'HEAD', cwd=cwd).stdout.strip()} (merged={merged})")
        run_git(
            "tag",
            "-a",
            tag,
            "-m",
            f"Portfolio Performance CLI release {tag} (synced from {args.upstream_repo} tag {tag})",
            cwd=cwd,
        )
        created_tags.append(tag)

    upstream_tip = f"refs/remotes/upstream/{args.upstream_branch}"
    merged_tip, tip_synced_files = merge_and_sync_versions(
        cwd=cwd,
        commit_ref=upstream_tip,
        message=f"Merge upstream {args.upstream_repo}@{args.upstream_branch} into {args.target_branch}",
        summary_path=args.github_step_summary,
    )
    if tip_synced_files:
        pom_ver = sync_cli_versions.read_parent_maven_version(cwd / "portfolio-app" / "pom.xml")
        version_syncs.append(f"{args.upstream_branch} -> {pom_ver}")
    if merged_tip:
        print(f"Merged upstream {args.upstream_branch} into {args.target_branch}.")

    final_head = run_git("rev-parse", "HEAD", cwd=cwd).stdout.strip()
    branch_updated = final_head != initial_head

    push_refs: list[str] = []
    if branch_updated:
        push_refs.append(f"HEAD:refs/heads/{args.target_branch}")
    for tag in created_tags:
        push_refs.append(f"refs/tags/{tag}")

    workflow_files_changed: list[str] = []
    if branch_updated:
        workflow_files_changed = [
            line.strip()
            for line in run_git(
                "diff",
                "--name-only",
                f"{initial_head}..{final_head}",
                "--",
                ".github/workflows/",
                cwd=cwd,
            ).stdout.splitlines()
            if line.strip()
        ]

    if push_refs and not args.dry_run:
        if workflow_files_changed and not args.using_custom_token:
            sys.stderr.write(
                "Warning: Upstream changes include workflow files "
                f"({', '.join(workflow_files_changed)}). Pushing with default GITHUB_TOKEN may be rejected "
                "unless secret UPSTREAM_SYNC_TOKEN (with contents:write and workflow scope) is configured.\n"
            )
        push = run_git("push", "--atomic", "origin", *push_refs, cwd=cwd, check=False)
        if push.returncode != 0:
            sys.stderr.write(f"git push failed:\n{push.stdout}\n{push.stderr}\n")
            if workflow_files_changed and not args.using_custom_token:
                write_step_summary(
                    args.github_step_summary,
                    [
                        "### Upstream Sync Push Blocked (Workflow Permission Required)",
                        "Upstream modified files under `.github/workflows/`:",
                        *[f"- `{wf}`" for wf in workflow_files_changed],
                        "",
                        "GitHub's default `GITHUB_TOKEN` cannot push commits that modify workflow files.",
                        "Configure a repository secret named `UPSTREAM_SYNC_TOKEN` (PAT with `repo` + `workflow` scope) "
                        "or merge upstream locally once.",
                    ],
                )
            return push.returncode
        print(f"Pushed atomically to origin: {', '.join(push_refs)}")
    elif push_refs and args.dry_run:
        print(f"[dry-run] Would push atomically to origin: {', '.join(push_refs)}")
    else:
        print(f"Already up to date with {args.upstream_repo}@{args.upstream_branch}; no new upstream tags.")

    should_call_release = (not args.dry_run) and (not args.using_custom_token) and bool(created_tags)

    write_github_output(
        args.github_output,
        {
            "branch_updated": "true" if branch_updated else "false",
            "new_tags": json.dumps(created_tags, separators=(",", ":")),
            "should_call_release": "true" if should_call_release else "false",
        },
    )

    summary_lines = [
        "### Upstream Sync Summary",
        f"- **Upstream**: `{args.upstream_repo}@{args.upstream_branch}`",
        f"- **Target branch**: `{args.target_branch}` ({'updated' if branch_updated else 'unchanged'}: `{initial_head[:7]}` → `{final_head[:7]}`)",
        f"- **Mode**: {'dry-run (nothing pushed)' if args.dry_run else 'live push'}",
        f"- **New tags copied**: {', '.join(f'`{t}`' for t in created_tags) if created_tags else '_none_'}",
    ]
    if version_syncs:
        summary_lines.append(f"- **CLI module version syncs**: {', '.join(f'`{s}`' for s in version_syncs)}")
    if created_tags and not args.dry_run:
        trigger_mode = (
            "native `push.tags` trigger via `UPSTREAM_SYNC_TOKEN`"
            if args.using_custom_token
            else "reusable workflow `cli-release.yml` via `workflow_call`"
        )
        summary_lines.append(f"- **CLI release trigger**: {trigger_mode}")
    write_step_summary(args.github_step_summary, summary_lines)

    return 0


if __name__ == "__main__":
    raise SystemExit(main())
