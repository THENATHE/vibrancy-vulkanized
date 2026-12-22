# Changes from upstream

The master record of how this fork differs from Vibrancy. The base is upstream's `v6` branch at `b71936c5fd33a47614bc8880c8add54c60e418d6` (tag `upstream-v6-base-2026-12-21`).

Details live in one file per area under `docs/changes/`. This page lists the areas and sets the rules.

## Areas

| Area | Record | State |
|---|---|---|
| Port to Minecraft 26.4 and to the game's backend-neutral graphics layer | [`changes/port-26.4.md`](changes/port-26.4.md) | Written |
| Settings, config screen, 4.3.8 light packs and missing block data | [`changes/settings-and-resources.md`](changes/settings-and-resources.md) | Written |
| Light on water, glass and entities, highlights, flicker, the light limit and smooth vanilla light | [`changes/render-features.md`](changes/render-features.md) | Written |
| Hardware ray traced shadows of block lights | [`changes/hardware-ray-tracing.md`](changes/hardware-ray-tracing.md), design in [`RT-DESIGN.md`](RT-DESIGN.md) | Written |
| Faux PBR and raking light on terrain | [`changes/surface-shading.md`](changes/surface-shading.md) | Written |
| Less work per frame for entities, lights and terrain | [`changes/performance-sweep.md`](changes/performance-sweep.md) | Written |
| Bounced light and smooth light in the air, with and without ray tracing | [`changes/ambient-light.md`](changes/ambient-light.md) | Written |
| Faults fixed before the first release | [`changes/bug-sweep.md`](changes/bug-sweep.md) | Written |
| The whole code in Java instead of Kotlin, with the same behaviour | [`changes/java-rewrite.md`](changes/java-rewrite.md) | Written |
| Documentation | This folder, plus `README.md`, `CHANGELOG.md` and `CREDITS.md` in the repository root. The pictures in `images/` come from the scenario `readme` and `qa/readme_images.py` | Written |

Add a row here when a new area starts.

## Decisions that apply everywhere

| | Upstream v6 | Fork |
|---|---|---|
| Name | Vibrancy | Vibrancy: Vulkanized |
| Mod id | `vibrancy` | `vibrancy_vulkanized`, provides `vibrancy` |
| Asset namespace | `vibrancy` | Unchanged |
| Language | Kotlin, with Java for mixins | Java since 0.3.0 |
| Upstream's code | `net.typho.vibrancy` | Same package and mostly the same class names, so files can still be found |
| New subsystems | | `com.thenathe.vibrancyvulkanized` |
| Icon | Vibrancy's | Its own, drawn by `qa/make_icon.py`. Upstream's banner and title stay in the repository and are not used |
| Licence | MIT | MIT, both copyright notices kept |

These are the agreed rules. The area records say when each was put into the code.

## Java instead of Kotlin

Upstream is written in Kotlin, and so was this fork up to 0.2.0. Since 0.3.0 all of it is Java, and Fabric Language Kotlin is not needed any more. Nothing else changed: same settings, resource formats, shaders and pictures. A class that was in `src/main/kotlin/` is in `src/main/java/` now, in the same package. Records written before that name the `.kt` files.

The Kotlin version stays in the history. `dcaa5728` is the last commit with it. See [`changes/java-rewrite.md`](changes/java-rewrite.md).

## Rules for recording changes

1. A change is recorded in the same commit, or the same merge, that makes it.
2. Every entry names the upstream file it touches. If code or an idea came from upstream, it also names the commit.
3. For 4.3.8, give the commit, not only the version. The release (`b8ea42a3`) and the tag (`2429b5dc`) are different code.
4. "Adopted" means taken from upstream. Say whether it was copied, adapted or rewritten from the idea.
5. Fixes to v6 refer to the fault number in [ADOPTION-PLAN.md](ADOPTION-PLAN.md) where there is one.
6. Record what was measured and how. If an effect was not measured, say so.
7. Empty sections stay, with "None", so a reader knows they were considered.

## Template

Copy this into `docs/changes/<area>.md`.

```markdown
# <Area>

One paragraph: what this area covers and why it was done.

- Upstream base: <commit>
- Fork commits: <first>..<last>
- State: in progress | complete

## Added

New behaviour or code that upstream does not have.

- **<Name>**: what it does. Files: `<path>`.

## Changed

Upstream code that now works differently.

- **<Name>**: before, after and why. Upstream: `<path>` at `<commit>`. Fault: <number, if any>.

## Adopted from 4.3.8

- **<Name>**: copied | adapted | rewritten. Upstream: `<path>` at `<commit>`. Differences: <...>.

## Removed or deferred

- **<Name>**: why, and what would bring it back.

## Optimizations

- **<Name>**: what is cheaper now. Measured: <setup and numbers, or "not measured">. Effect on the picture: <...>.

## Known risks

- <What may break, on which hardware or versions, and how to notice.>
```
