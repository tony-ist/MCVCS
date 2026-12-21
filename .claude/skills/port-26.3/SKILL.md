---
name: port-26.3
description: Port a version released for Minecraft 26.2 to Minecraft 26.3 by merging its tag into mc-26.3, adapting it and testing it. Run after port-26.2. Commits locally, does not push or release.
disable-model-invocation: true
argument-hint: "[version, latest 26.2 release by default]"
allowed-tools: PowerShell(git status *), PowerShell(git fetch *), PowerShell(git tag -l *), PowerShell(git log *), PowerShell(git show *), PowerShell(git diff *), PowerShell(git grep *), PowerShell(git merge-base *), PowerShell(git switch mc-26.3), PowerShell(git merge --no-ff --no-commit *), PowerShell(git add *), PowerShell(git commit *), PowerShell(.\gradlew.bat *), Read, Edit, Write, Glob, Grep
---

Releases flow one way: `main` (26.1.2) → `mc-26.2` → `mc-26.3`. Each is merged up, never re-ported from scratch. Merge from 26.2, not from `main`, so the work already done for 26.2 comes along.

Version: `$ARGUMENTS`. If empty, take the newest tag from `git tag -l "*+mc26.2" --sort=-v:refname`. Source = `<version>+mc26.2`.

Use PowerShell only.

1. **Check.** Stop and tell the user what to do if any of these fails:
   - The working tree is clean.
   - After `git fetch origin --tags`, the source tag exists. If not, it needs `/port-26.2` and then `/release publish` on `mc-26.2`.
   - If no version was given and `git tag -l "*+mc26.1.2" --sort=-v:refname` has a newer one, ask whether to port the older version or do `/port-26.2` first.
   - `git switch mc-26.3` works and the branch is not behind `origin/mc-26.3`. Never create the branch yourself.
   - The version is not merged yet: `git merge-base --is-ancestor <source> HEAD` exits with 1. On 0 it already is: say so and give the next step from step 7.
2. **Merge.** Note `<base>` = `git merge-base <source> HEAD`, read `git log --oneline <base>..<source>`, then `git merge --no-ff --no-commit <source>`.
3. **Resolve conflicts.** Take what the release does and write it with the APIs `mc-26.3` uses.
   - See what the release changed with `git diff <base> <source> -- <file>` and what the port changed with `git diff <base> mc-26.3 -- <file>`. Keep both; never take one whole side without checking the other.
   - Where both branches solved the same thing differently, take the 26.2 way unless 26.3 needs its own. The less the two differ, the easier the next merge.
   - `version` in `gradle.properties` comes from the release. Everything tied to the Minecraft version stays as on `mc-26.3`: `minecraft_version`, `loader_version`, `fabric_api_version`, `modmenu_version`, `"minecraft"` in `fabric.mod.json`, the README requirement.
   - `sodium_version` must be a Sodium build for 26.3 (https://modrinth.com/mod/sodium/versions). If there is none, ask the user what to do with Sodium support.
4. **Adapt.** Files that merged cleanly can still use old APIs. Compile with `.\gradlew.bat classes clientClasses gametestClasses` and fix until it passes. Known changes from 26.2:

   | 26.2 | 26.3 |
   |---|---|
   | `com.mojang.blaze3d.pipeline.*`, `.textures.*`, `GpuFormat`, `CompareOp` | mostly moved to `com.mojang.renderpearl.api.*` |
   | `GLFW.GLFW_KEY_B`, `GLFW_KEY_KP_5`, `GLFW_KEY_ENTER` | `InputConstants.KEY_B`, `KEY_NUMPAD5`, `KEY_RETURN` |
   | `InputConstants.Type.KEYSYM` | `InputConstants.Type.KEYBOARD` |
   | `buf.readList(STATE_CODEC)`, `buf.writeCollection(...)` | `BlockPalette.STATES_CODEC.decode(buf)`, `.encode(buf, palette)` |
   | `RenderSystem.outputColorTextureOverride` in build previews | `PictureInPictureRendererAccessor` |

   These compile but break in game, so search the merged changes for them:
   - The left mouse button is 1, not 0: use `InputConstants.MOUSE_BUTTON_LEFT`, never a number, in tests too.
   - Block state NBT keys are `id` and `properties`, not `Name` and `Properties`. Builds saved by older versions still use the old ones, see `SpongeSchematic.blockState`.
   - Numpad key codes are not in digit order: 0 comes after 9.
   - Translucent terrain is drawn inside an open render pass, so the mod's own meshes are drawn later, into `gameRenderer.mainRenderTarget()`: at `LevelRenderEvents.AFTER_RENDER_PASS` if blocks in front should hide them, at `END_MAIN` only if they show through blocks. By `END_MAIN` the depth is already cleared.
   - Opening a screen puts the cursor back where the real mouse is: in tests, move it before scrolling or hovering.
   - The owner of a singleplayer world has every permission, whatever the ops list says. For a lower level in tests, see `VcsDeletePermissionGameTest.setGuest`.

   For other API changes, look at how `mc-26.3` already does it and at the Minecraft sources. Do not guess.
5. **Check that nothing was lost.**
   - Read `git diff <source>`. Everything left must be there because of 26.3. Anything else is a release change dropped in a conflict, or an old leftover: fix it.
   - `git grep -n -F "26.2"` shows only intended mentions, and `git diff --check` finds no conflict markers.
6. **Test**, then look at the screenshots, not only at pass or fail. Run with `.\gradlew.bat runClientGameTest "-Pgametest=<names>"`:
   - tests for what the release added or changed, and for every file that conflicted;
   - always `VcsPreviewCommandGameTest,VcsDiffCommandGameTest,VcsPlacePreviewGameTest,VcsBuildBrowserGameTest`, as rendering breaks most often;
   - always `VcsSchematicFormatGameTest,VcsMigrationGameTest,VcsSelectHotkeyGameTest`, for the NBT and key changes above;
   - if previews or rendering changed and Sodium is supported, `VcsPreviewCommandGameTest` again with `"-Psodium=<sodium_version from gradle.properties>"`.

   Then stage the result and commit the merge: `Port <version> to Minecraft 26.3`, with a short body on what needed more than a rename.
7. **Report** what was adapted, which tests ran and their results. Next step for the user: `/release publish` on `mc-26.3`.

If you get stuck, leave the merge in progress and say what is left. Do not abort it.

A bug that also exists on an older version is not fixed here: report it, so it is fixed on the oldest branch that has it and merged up.

Never push, tag, squash, rebase, or merge `mc-*` into an older version's branch.
