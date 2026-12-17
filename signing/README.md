# Release builds

Run `gh workflow run release.yml` on main. The default selector compares each platform with its own last successful build from this workflow. It searches the last 20 successful runs and rebuilds when there is no matching baseline. Force a particular target with `-f platform=mac`, `android` or `both`. Explicit targets bypass the comparison. Shared tests run on every dispatch. The two platform jobs can run concurrently. Android runs Robolectric Compose tests alongside Gradle and checks the optimized APK statically. Verify the signed build on the Pixel as described in android/ci/README.md. Only successful builds with passing checks are staged.

The Mac caches exact compiler outputs for Swift and Objective-C separately. Changes to the compiler, SDK, build script or relevant sources invalidate those objects. Re-linking, packaging, native recovery tests and binary verification still run on cache hits. Android uses the Gradle setup action, task caching, parallel execution and incremental Kotlin compilation and configuration caching. Release builds shrink code and resources with R8. The mapping file is retained as a separate private CI artifact.

## Signing host

Use a fresh private directory outside the checkout. Keep the checkout at the exact successful workflow commit. Set C2_TOOLS to the directory containing rcodesign, c2identity and droid if it differs from the parent of the checkout. Never commit keys or passwords.

Run `bash /path/to/c2-link/signing/prepare.sh RUN_ID vX.Y.Z`. The script verifies the workflow and staging commit, signs the selected platforms, checks the signatures and prepares packages. Create a private draft release for that tag at the same source commit. In a separate worktree based on that commit, add only TAG, SHA256SUMS and the listed ZIP or APK files under packages. Push the worktree as a new branch matching `signed-v*-upload`. The stage workflow verifies the signatures, checks draft status, uploads the assets and checks the downloaded copies. It never publishes the draft.
