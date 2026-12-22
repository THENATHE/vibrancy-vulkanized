# For the original author, and for anyone reusing this code

Thank you for Vibrancy. This fork was made with respect for that work, and this page exists so that anything useful in it is easy to take back.

## The short version

- Everything here is MIT. Take any part, in any form, for any version of Vibrancy or anything else. You do not need to ask.
- The one condition is the licence's own: keep the copyright and licence text with copies or substantial portions.
- Nobody expects a reply, a review or a merge. The fork does not open issues or pull requests on the upstream repository.

## Finding a change

1. [CHANGES-FROM-UPSTREAM.md](CHANGES-FROM-UPSTREAM.md) lists the areas of work.
2. Each area has a record in `docs/changes/` that names the upstream files it touched.
3. The base commit is tagged, so git can show the exact difference. `dcaa5728` is the last commit before the fork was rewritten in Java. Up to there its files are Kotlin like upstream's and can be compared line by line:

```sh
# Everything the fork changed in upstream's code
git diff upstream-v6-base-2026-12-21..dcaa5728 -- src/main/kotlin/net/typho src/main/java/net/typho

# One file
git log -p upstream-v6-base-2026-12-21..dcaa5728 -- src/main/kotlin/net/typho/vibrancy/storage/RaytracedLight.kt
```

Because the fork keeps upstream's history, its commits up to `dcaa5728` can be cherry-picked into the original repository. Later ones change Java code and have to be carried over by hand.

## What was kept the same on purpose

- **Package names.** Upstream's code stays in `net.typho.vibrancy`. New subsystems are in `com.thenathe.vibrancyvulkanized`, so the line between the two is clear.
- **File layout.** Files are not moved or reformatted without a reason.
- **The asset namespace `vibrancy`** and v6's resource formats, so resource packs can serve both mods.

## Fixes that may be useful by themselves

[ADOPTION-PLAN.md](ADOPTION-PLAN.md) lists faults found while reading v6 at `b71936c5`, with file and line. Many have small fixes that do not depend on the port. Three examples:

- `RaytracedLight.kt:174-176` divides coordinates by 16, which misses sections at negative coordinates. `shr 4` corrects it.
- `BlockLightInfoLoader.kt:43-48` merges the parent over the child, so a child file cannot override its parent.
- `shadow_map_dynamic.vsh:19-20` assumes a radius of 16, so entity shadows are wrong for smaller lights.

They were found by reading, and the list separates what follows from the code from what is only suspected. v6 is unfinished work, and some of this was probably on your list already.

[OPTIMIZATION-OPPORTUNITIES.md](OPTIMIZATION-OPPORTUNITIES.md) does the same for performance.

## Using the name

The fork is called "Vibrancy: Vulkanized" and says clearly that it is not the original and is not endorsed by you. If you would like the name, artwork or wording changed, please say so and it will be treated as a priority.
