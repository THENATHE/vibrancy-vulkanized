# Working with upstream

How the repository relates to the original one, and how to look at or bring in newer upstream work.

## Layout

| Item | Meaning |
|---|---|
| `main` | The fork |
| Remote `upstream` | https://github.com/TheTypholorian/vibrancy, read only. Its push address is `DISABLED-never-push-to-upstream`, so a push fails. |
| Tag `upstream-v6-base-2026-12-21` | `b71936c5`, the commit the fork started from |
| Tag `upstream-4.3.8-reference` | `2429b5dc`, the end of upstream's `1.21` branch |
| Tag `upstream-4.3.8-release` | `b8ea42a3`, the closest match to the published 4.3.8 jar. See [UPSTREAM-COMPARISON.md](UPSTREAM-COMPARISON.md). |

In a new clone, add the remote and disable pushing before anything else:

```sh
git remote add upstream https://github.com/TheTypholorian/vibrancy
git remote set-url --push upstream DISABLED-never-push-to-upstream
git fetch upstream
```

## House rules

- Never push to upstream, and do not open issues or pull requests there.
- Do not write `@` names or links to upstream issues in commit messages. GitHub can turn them into notifications.
- Fetching is always fine and notifies nobody.

## Seeing what is new

```sh
git fetch upstream
BASE=upstream-v6-base-2026-12-21

git log --oneline $BASE..upstream/v6
git diff --stat $BASE..upstream/v6
```

If `git merge-base --is-ancestor $BASE upstream/v6` fails, upstream has rewritten the branch. Compare the trees with `git diff` and do not merge.

To see which files both sides changed, which is where conflicts will be:

```sh
comm -12 <(git diff --name-only $BASE..upstream/v6 | sort) \
         <(git diff --name-only $BASE..main | sort)
```

This needs bash or zsh. Since the fork is Java, its files under `src/main/java/net/typho/vibrancy/` don't match upstream's under `src/main/kotlin/` here. Look for the same class name.

## Bringing changes in

Work on a branch, never directly on `main`.

Upstream is written in Kotlin and this fork in Java, so changes to upstream's Kotlin files cannot be merged. Git reports each as a conflict with a deleted file. Never keep a `.kt` file, the build has no Kotlin compiler.

- **Shaders, resources and mixins:** `git cherry-pick -x <commit>`. The `-x` records the original commit id.
- **Kotlin code:** write the change again in the Java class of the same name, and name the source commit in the change record.
- **Most of what is new:** do the same commit by commit. `git merge upstream/v6` only helps with the files that aren't Kotlin.
- **An idea, after the code has drifted apart:** rewrite it, and name the source commit in the change record.

Then:

1. Record it in `docs/changes/`, following [CHANGES-FROM-UPSTREAM.md](CHANGES-FROM-UPSTREAM.md).
2. After a full merge, add a tag such as `upstream-v6-sync-YYYY-MM-DD` at the merged upstream commit, and use it as `BASE` from then on. Do not move the old tags.
3. Check whether upstream fixed any fault listed in [ADOPTION-PLAN.md](ADOPTION-PLAN.md) and prefer its fix if it is as good.

## What to watch for

| Area | Why |
|---|---|
| `storage/RaytracedLight.kt`, `BlockLightStorage.kt`, `EntityShadowBuffer.kt`, `SubtleLightSection.kt` | Upstream calls OpenGL directly here. The fork replaced those calls, so new calls will not work on Vulkan. |
| `mixin/render/` | Casts to OpenGL classes of the game |
| `mixin/normal/` | Tied to exact Sodium internals. Check after every Sodium update. |
| `shaders/` | Loose uniforms such as `u_LightRadius` have no equivalent on Vulkan |
| `BlockLightType.kt`, `BlockLightInfoLoader.kt`, `assets/minecraft/rtx/` | A format change affects resource packs. Upstream has changed the format once already. |
| `gradle.properties` | `publish.modrinth=vibrancy` is upstream's project. **Do not let a merge bring it back.** |
| `src/main/templates/fabric.mod.json` | Holds upstream's id and links |
| `README.md`, `LICENSE` | Keep the fork's versions, and keep both copyright notices |

To find direct OpenGL use in newly merged code:

```sh
git diff $BASE..upstream/v6 -- src | grep -E '^\+.*(\bgl[A-Z]|lwjgl\.opengl|GlStateManager)'
```

## Other upstream branches

The comparison document lists upstream's experimental branches and what is worth reading in each. Look at one without checking it out:

```sh
git ls-tree -r --name-only upstream/wedges_again
git show upstream/wedges_again:src/main/kotlin/net/typho/vibrancy/LightManager.kt
```
