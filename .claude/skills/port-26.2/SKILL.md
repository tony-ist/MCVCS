---
name: port-26.2
description: Port a released version from main (Minecraft 26.1.2) to Minecraft 26.2 by merging its tag into mc-26.2, adapting it and testing it. Commits locally, does not push or release.
disable-model-invocation: true
argument-hint: "[version, latest release by default]"
allowed-tools: PowerShell(git status *), PowerShell(git fetch *), PowerShell(git tag -l *), PowerShell(git log *), PowerShell(git show *), PowerShell(git diff *), PowerShell(git grep *), PowerShell(git merge-base *), PowerShell(git switch mc-26.2), PowerShell(git merge --no-ff --no-commit *), PowerShell(git add *), PowerShell(git commit *), PowerShell(.\gradlew.bat *), Read, Edit, Write, Glob, Grep
---

Releases flow one way: `main` (26.1.2) → `mc-26.2` → `mc-26.3`. Each is merged up, never re-ported from scratch.

Version: `$ARGUMENTS`. If empty, take the newest tag from `git tag -l "*+mc26.1.2" --sort=-v:refname`. Source = `<version>+mc26.1.2`.

Use PowerShell only.

1. **Check.** Stop and tell the user what to do if any of these fails:
   - The working tree is clean.
   - After `git fetch origin --tags`, the source tag exists. If not, it must first be released from `main` with `/release`.
   - `git switch mc-26.2` works and the branch is not behind `origin/mc-26.2`. Never create the branch yourself.
   - The version is not merged yet: `git merge-base --is-ancestor <source> HEAD` exits with 1. On 0 it already is: say so and give the next steps from step 7.
2. **Merge.** Note `<base>` = `git merge-base <source> HEAD`, read `git log --oneline <base>..<source>`, then `git merge --no-ff --no-commit <source>`.
3. **Resolve conflicts.** Take what the release does and write it with the APIs `mc-26.2` uses.
   - See what the release changed with `git diff <base> <source> -- <file>` and what the port changed with `git diff <base> mc-26.2 -- <file>`. Keep both; never take one whole side without checking the other.
   - `version` in `gradle.properties` comes from the release. Everything tied to the Minecraft version stays as on `mc-26.2`: `minecraft_version`, `fabric_api_version`, `modmenu_version`, `sodium_version`, `"minecraft"` in `fabric.mod.json`, the README requirement.
4. **Adapt.** Files that merged cleanly can still use old APIs. Compile with `.\gradlew.bat classes clientClasses gametestClasses` and fix until it passes. Known changes from 26.1.2:

   | 26.1.2 | 26.2 |
   |---|---|
   | `minecraft.screen`, `minecraft.setScreen(x)` | `minecraft.gui.screen()`, `minecraft.gui.setScreen(x)` |
   | `client.gui.getChat()`, `client.getChatListener()` | `client.gui.hud.getChat()`, `client.gui.chatListener()` |
   | `gameRenderer.getMainCamera()` | `gameRenderer.mainCamera()` |
   | `client.getMainRenderTarget()` | `client.gameRenderer.mainRenderTarget()` |
   | `singleplayer.getClientLevel().waitForChunksRender()` | `singleplayer.getConnection().waitForChunksRender()` |
   | `ClientChunkCacheMixin` | `SectionOcclusionGraphMixin` |

   These compile but look wrong in game:
   - Depth is reversed: nearer is greater, so `LESS_THAN_OR_EQUAL` becomes `GREATER_THAN_OR_EQUAL`.
   - The Sodium mixins (`client/mixin/sodium`) do nothing, without an error, when their targets are not in the Sodium build for 26.2.

   For other API changes, look at how `mc-26.2` already does it and at the Minecraft sources. Do not guess.
5. **Check that nothing was lost.**
   - Read `git diff <source>`. Everything left must be there because of 26.2 or already have been on `mc-26.2`. Anything else is a release change dropped in a conflict: put it back.
   - `git grep -n -F "26.1.2"` shows only intended mentions, and `git diff --check` finds no conflict markers.
6. **Test**, then look at the screenshots, not only at pass or fail. Run with `.\gradlew.bat runClientGameTest "-Pgametest=<names>"`:
   - tests for what the release added or changed, and for every file that conflicted;
   - always `VcsPreviewCommandGameTest,VcsDiffCommandGameTest,VcsPlacePreviewGameTest,VcsBuildBrowserGameTest`, as rendering breaks most often;
   - if previews or rendering changed, `VcsPreviewCommandGameTest` again with `"-Psodium=<sodium_version from gradle.properties>"`.

   Then stage the result and commit the merge: `Port <version> to Minecraft 26.2`, with a short body on what needed more than a rename.
7. **Report** what was adapted, which tests ran and their results. Next steps for the user: `/release publish` on `mc-26.2`, then `/port-26.3`.

If you get stuck, leave the merge in progress and say what is left. Do not abort it.

A bug that also exists on `main` is not fixed here: report it, so it is fixed on `main` and merged up.

Never push, tag, squash, rebase, or merge `mc-*` into `main`.
