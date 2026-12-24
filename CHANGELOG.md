# Agent Changelog

Record each agent task that changes tracked files as a separate entry. Add the
entry in the same commit as the change, and include the date, agent, summary,
and verification result. Keep entries concise and do not rewrite prior entries.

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
| 2026-12-23 | OpenCode | Remove the blanket restriction on pushing commits to a remote | Docs only; no code changed |
| 2026-12-23 | OpenCode | Move agent change records from `AGENTS.md` into this separate changelog and make it the required log for future agent changes | Docs only; `git diff --check` passes |
