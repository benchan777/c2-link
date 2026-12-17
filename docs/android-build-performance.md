# Android build timing and release checks

## Where the 40 minutes went

Seven serial UI workflow attempts spanned 40m40s from 12:34:23 to 13:15:03 UTC on December 17, 2026. Five failed and two passed. Workflow time was 37m16s (92% of the interval). The other 3m24s fell between attempts. Editing, analysis and dispatch time cannot be separated further from Actions timestamps. This was a retry cycle, not a single compilation or a typical duration estimate.

| Run | 50053961189 | 50055250295 | 50056642116 | 50057613553 | 50058660266 | 50059710072 | 50060403083 |
|---|---|---|---|---|---|---|---|
| Seconds | 397 | 429 | 289 | 304 | 302 | 183 | 332 |

The baseline emulator job spent 52s restoring the image, 15s checking the SDK, about 90s booting cold with insufficient space for the cached AVD, 45s in a readiness timeout and about 48s launching and exercising the app. Other setup, installation and artifact steps account for the balance. Avoiding that entire lifecycle was the largest available improvement.

## Controlled comparison

Same 2.7 application sources, Android-only release dispatch, private staging and local signing. [Before](https://github.com/benchan777/c2-link/actions/runs/50062337540) at 20627c2 and [after](https://github.com/benchan777/c2-link/actions/runs/50065179901) at ad219ef. Jobs overlap. Each CI timing is one observation and depends on the runner and cache state.

| Phase | Runs before / after | Before | After | Evidence and adjustment |
|---|---:|---:|---:|---|
| Dispatch through private staging | 1 / 1 | 327s | 120s | Replace emulator gate with parallel JVM checks |
| Initial queue | 1 / 1 | 4s | 3s | Dispatch to first job |
| Portable regressions | 1 / 1 | 21s | 12s | Same shared suite |
| Android release job | 1 / 1 | 45s | 66s | Gradle 17s → 27s, both 26 executed and 24 cached including Kotlin and R8. Added static checks. No speedup here |
| UI job | 1 / 1 | 311s | 106s | Five Robolectric tests and ten screenshots replace emulator instrumentation |
| Staging job | 1 / 1 | 7s | 9s | Private artifacts, unchanged workflow |
| Fetch, sign and verify | 1 / 1 | 5.866s | 4.643s | Same signing script and identity |
| Warm debug, unchanged | 3 / 3 | 1.907s | 1.369s | Median, reuse configuration |
| Warm debug, fresh Kotlin edit | 3 / 3 | 6.237s | 5.215s | Median, reuse configuration and incremental compilation |

The staged workflow was 63% faster. The JVM job included 49s of Gradle work with 14 executed and 16 cached tasks. All five tests ran. The before and after signed APKs compared byte for byte equal with SHA-256 `d2e3741c52b708df3d1b51a81af3dc8255367e9a25d0be6c614acbb0e9287007`. Physical acceptance is separate and was not performed here.

A prior [changed-source build](https://github.com/benchan777/c2-link/actions/runs/50051943795) took 398s including 246s for release Gradle. When Kotlin and R8 miss cache, compilation and optimization may dominate. The separate [historical draft verification and upload](https://github.com/benchan777/c2-link/actions/runs/50053230902) took 31s including queue time. No diagnostic release was published. Setup, migration debugging and the cancelled intermediate hybrid run are excluded from the matched comparison.

## Local Gradle profiles

Gradle 9.4.1 installed directly, AGP 9.2.1, Kotlin 2.3.10, JDK 21, SDK 37. The first debug assembly includes app dependency resolution after toolchain setup. Kotlin took 97.65s overlapping external dex merging. The project already enabled task caching, parallel execution and incremental Kotlin. Configuration caching was enabled explicitly in release CI and is now also the local default.

For the local comparison use the same checkout, daemon and caches, with `gradle assembleDebug --offline --profile` and either `--no-configuration-cache` or `--configuration-cache` from android. After priming, measure three unchanged builds and three distinct equivalent Kotlin label edits per mode, alternating modes for the edits. Restore the original source afterward. Replaying an identical edit can restore compiled outputs and is excluded from edit medians. Cache storage costs time on the first run. Profile zeros on reuse denote skipped or unreported phases. Task durations overlap.

| Run | Wall s | Startup | Config | Resolution | Longest task | Task outcomes |
|---|---:|---:|---:|---:|---|---|
| provision | 164.044 | 1.316s | 0.197s | 19.128s | mergeExtDexDebug 1m44.09s | 37 executed |
| baseline-warm | 2.967 | 1.199s | 0.473s | 0.532s | processDebugNavigationResources 0.319s | 37 up-to-date |
| before-repeat1 | 2.131 | 1.001s | 0.265s | 0.154s | processDebugNavigationResources 0.325s | 37 up-to-date |
| before-repeat2 | 1.907 | 1.019s | 0.120s | 0.131s | processDebugNavigationResources 0.122s | 37 up-to-date |
| before-repeat3 | 1.342 | 0.737s | 0.095s | 0.097s | processDebugNavigationResources 0.092s | 37 up-to-date |
| configured | 3.648 | 1.538s | 0.270s | 0.147s | processDebugNavigationResources 0.065s | 37 up-to-date |
| after-repeat1 | 1.458 | 0s | 0s | 0s | createDebugApkListingFileRedirect 0.097s | 37 up-to-date |
| after-repeat2 | 1.369 | 0s | 0s | 0s | processDebugNavigationResources 0.085s | 37 up-to-date |
| after-repeat3 | 1.282 | 0s | 0s | 0s | processDebugNavigationResources 0.148s | 37 up-to-date |
| unique-before1 | 9.37 | 0.650s | 0.080s | 0.069s | compileDebugKotlin 5.217s | 4 executed, 33 up-to-date |
| unique-after1 | 4.99 | 0s | 0s | 0s | compileDebugKotlin 3.197s | 4 executed, 33 up-to-date |
| unique-after2 | 6.378 | 0s | 0s | 0s | compileDebugKotlin 3.754s | 4 executed, 33 up-to-date |
| unique-before2 | 6.237 | 1.134s | 0.166s | 0.095s | compileDebugKotlin 3.151s | 4 executed, 33 up-to-date |
| unique-before3 | 5.631 | 1.017s | 0.185s | 0.117s | compileDebugKotlin 2.914s | 4 executed, 33 up-to-date |
| unique-after3 | 5.215 | 0s | 0s | 0s | compileDebugKotlin 2.844s | 4 executed, 33 up-to-date |
| allui | 31.742 | 0s | 0s | 0s | testDebugUnitTest 29.067s | 2 executed, 28 up-to-date |
| repeatui | 1.389 | 0s | 0s | 0s | processDebugResources 0.059s | 30 up-to-date |
| forcedui | 36.288 | 0s | 0s | 0s | testDebugUnitTest 34.943s | 1 executed, 29 up-to-date |

The last three rows exercise the five-test Compose suite after a test edit, unchanged, and with only the test task forced. CI always forces the test task. Robolectric 4.18.1 runs offline against a Gradle-managed, pinned API 37 runtime after provisioning. Retain the Gradle cache between runs and keep signing material outside it.

See [Android checks](../android/ci/README.md) for the development loop and Pixel checklist. The previous emulator exercised a test-signed optimized build. The new suite tests debug Compose behavior on the JVM. Static analysis catches missing startup classes but cannot prove a successful launch, Bluetooth reliability, background service survival or USB communication.
