# AGENTS.md

Instructions for AI coding agents (and humans) working in this repository.
Read this before changing code. It describes how work is verified, logged, and
committed here.

## What this project is

BedrockCracker is a Fabric client mod that recovers the seed of a Minecraft
Bedrock world by analysing bedrock patterns. It runs an overworld search and a
Nether search, using CPU workers and an optional OpenCL GPU path.

- Minecraft 26.3, Fabric Loader, Fabric API
- Java 25, Gradle with Fabric Loom
- Root package: `me.miran.bedrockcracker`
- Mod id: `bedrockcracker`; the project version lives in `gradle.properties`

## Repository map

| Path | Contents |
| --- | --- |
| `src/main/java/me/miran/bedrockcracker/` | Mod code: entry point `BedrockCracker.java`, `command/`, `api/`, `cracker/` (overworld plus `nether/` CPU/GPU), `util/` |
| `src/main/resources/` | `fabric.mod.json`, icon, OpenCL kernels under `assets/bedrockcracker/` |
| `src/test/java/me/miran/bedrockcracker/` | JUnit 5 tests and opt-in benchmark mains |
| `src/test/resources/` | Historical reference kernels and test assets |
| `docs/` | Audit and performance reports; release notes in `docs/releases/` |

## Build and verify

JDK 25 is required. Use the Gradle wrapper from the repository root.

Windows (PowerShell):

```powershell
.\gradlew.bat test
.\gradlew.bat clean test check build --console=plain
```

Linux/macOS:

```bash
./gradlew test
./gradlew clean test check build --console=plain
```

- `test` depends on `jar`, so packaging problems surface in a test run.
- Single test class: `.\gradlew.bat test --tests "me.miran.bedrockcracker.cracker.OverworldCrackerTest"`
- GPU tests skip themselves when native OpenCL cannot be initialised. A skip
  is not a failure, but mention it in your report.
- The benchmark tasks (`benchmarkOverworld`, `benchmarkNetherCpu`,
  `benchmarkNetherGpu`, `benchmarkRoofBitsets`, `benchmarkRoofGpu`,
  `benchmarkFullNether`) are opt-in and can be very slow. Do not run them
  unless the task is about performance.
- Run at least the test suite before committing. If you cannot run it, say so
  explicitly, and why.

## Code conventions

- Match the surrounding code: Java 25, 4-space indentation, UTF-8, no wildcard
  imports.
- Keep cracking math exact. Seeds at probability boundaries are covered by
  regression tests; do not "simplify" arithmetic in `Helper`, `CheckedRandom`,
  or the Nether bounds logic.
- OpenCL kernels are source code too: keep Java and kernel constants in sync,
  and put historical/reference kernels in test resources only.
- Performance changes should come with measurements and an update to the
  relevant `docs/*PERFORMANCE*.md` file. Behavioural changes should update
  `README.md` or the matching release note in `docs/releases/`.
- Do not reformat or refactor unrelated code in the same change.

## Safety rules

- The working tree may contain someone else's unfinished work. Never
  `git stash`, `git checkout -- .`, `git reset --hard`, or `git clean` it.
- Never force-push, rewrite history, amend someone else's commit, or push to a
  remote. Agents commit locally only.
- Never commit build output (`build/`, `.gradle/`, `logs/`, `run/`) or secrets.
- If a file looks unrelated to your task, leave it alone.

## Agent changelog

Every task that changes tracked files gets one entry in the table below. The
entry is committed together with the change it describes, so `git log` and the
changelog stay in sync. Keep entries to one line. Do not rewrite or delete old
entries. If the table gets unwieldy, move older rows to
`docs/agent-changelog-archive.md` in a dedicated commit.

| Date | Agent | Change | Verification |
| --- | --- | --- | --- |
| 2026-12-06 | OpenCode (SubQ Savant 1.4) | Add `AGENTS.md` with build/test guidance, changelog, and local-commit workflow | Docs only; no code changed |
| 2026-12-06 | OpenCode (SubQ Savant 1.4) | Inline the overworld positional RNG and parallelize the upper-seed search in `OverworldCracker` | `gradlew test` passes; `benchmarkOverworld` optimized median 0.956 ms/search (was 3.401), 18,264 bytes/search (was 19,957,800) |
| 2026-12-06 | OpenCode (SubQ Savant 1.4) | Sort overworld samples by ascending pass probability before the seed loop in `OverworldCracker` | `gradlew test` passes; 3 `benchmarkOverworld` runs median 0.784 ms/search, 18,296 bytes/search; no measurable gain because all 512 benchmark samples are at Y=-60 (equal 0.2 probability) |
| 2026-12-06 | OpenCode (SubQ Savant 1.4) | Parallelize GPU Nether host verification in `GpuRoofSearch` with a dedicated pool, deterministic chunk merge, and one-time invariant kernel args | `gradlew test` passes; `benchmarkRoofGpu` bitset device median 3.885-3.933 ms (was 3.886), wall 5.937-6.630 ms (was 5.964); host verification at 22,359 survivors 1.187-1.634 ms (was 1.421-1.839) |
| 2026-12-06 | OpenCode (SubQ Savant 1.4) | Compute the bitset kernel's 20 bucket offsets once per 4096-prefix group in local memory (`roof-filter.cl`) and launch one 64-item workgroup per group | `gradlew test` passes (GPU executed); `benchmarkRoofGpu` device median 2.755 ms (was 3.886), wall 4.404 ms (was 5.964), identical 2,841 survivors / 45 candidates |
| 2026-12-10 | OpenCode (GPT-6.1 Sol) | Pack adjacent GPU roof masks into ten paired tables and use five-bit GPU buckets with 32-item workgroups while retaining six-bit CPU buckets | `test check build` passes with GPU execution (33 isolated / 35 working-tree tests, zero skips); bounded GPU median 1.451 ms device / 2.680 ms wall; exhaustive CPU/GPU parity: 45 candidates, paired GPU 1.110 s |
| 2026-12-09 | OpenCode (Claude Opus 5) | Profile GPU search stages, overlap Nether candidate search with bedrock collection, and parallelize kernel phase-offset calculation | `gradlew test` passes (GPU executed); full-domain stage profile device median 1,215.9 ms, 1,359,044 survivors / 45 candidates |
| 2026-12-08 | OpenCode | Consolidate collector scans, root comparison derivation, and repeated test setup | `gradlew.bat test` passes; 33 tests, zero failures, errors, or skips |
| 2026-12-11 | OpenCode (GPT-6.1 Sol) | Cache canonical roof masks and XOR-permute each observation's table, with a paired construction benchmark and exact table regressions | `clean test check build` passes: 37 tests, zero skips; mask setup medians 18.12x faster (CPU layout), 15.77x (GPU layout); full-crack 10x not established |
| 2026-12-11 | OpenCode (GPT-6.1 Sol) | Add paired full-domain GPU baseline benchmark, profile synchronization/filtering variants, and remove a redundant finish before the blocking count read | `test check build` passes: 37 tests, zero skips; all full-domain variants preserve 45 candidates; 10x overall goal remains unmet |
| 2026-12-11 | OpenCode (GPT-6.1 Sol) | Add a submission-count probe with interleaved full-domain samples and document the filter-density floor that bounds the exhaustive GPU search | `test check build` passes: 37 tests, zero skips; 4-16 submissions ~1.2-1.3x faster than 64 with identical 45 candidates; 10x complete search not achievable on this hardware |

## Committing locally

When the task is done:

1. Review your own diff: `git status --short`, `git diff`, and
   `git diff --check` for whitespace errors.
2. Stage only the files you changed, by path:
   `git add path/to/File.java AGENTS.md`
   Never use `git add -A` or `git add .` in this repository.
3. Write a conventional commit message in the imperative mood:
   `fix: ...`, `perf: ...`, `docs: ...`, `test: ...`, `chore: ...`, `feat: ...`.
   Add a body when the reason is not obvious from the subject.
4. Commit locally with `git commit -m "..."`. Do not push.
5. Report the commit hash and anything you could not verify.

If a hook fails, fix the underlying issue. Do not bypass it with
`--no-verify`.

## Definition of done

- [ ] Change implemented and consistent with surrounding code
- [ ] `gradlew test` passes (or the failure/skip is explained)
- [ ] Docs updated when behaviour or performance changed
- [ ] Changelog entry added
- [ ] Local commit created, nothing pushed
