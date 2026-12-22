# Documentation

Start with the row that matches what you need.

| Document | Contents |
|---|---|
| [CHANGES-FROM-UPSTREAM.md](CHANGES-FROM-UPSTREAM.md) | What the fork added, changed, adopted and removed. The rules for recording changes. |
| [FOR-UPSTREAM.md](FOR-UPSTREAM.md) | For the original author, or anyone who wants to reuse part of the fork. |
| [SYNCING-WITH-UPSTREAM.md](SYNCING-WITH-UPSTREAM.md) | Repository layout, and how to bring in newer upstream work. |
| [UPSTREAM-COMPARISON.md](UPSTREAM-COMPARISON.md) | How v6 and 4.3.8 differ, subsystem by subsystem. |
| [ADOPTION-PLAN.md](ADOPTION-PLAN.md) | Faults found in v6, features to bring from 4.3.8, and the decisions made about them. |
| [OPTIMIZATION-OPPORTUNITIES.md](OPTIMIZATION-OPPORTUNITIES.md) | Where v6 does unnecessary work and what to do instead, with the state of each item in this fork. |
| [KNOWN-ISSUES.md](KNOWN-ISSUES.md) | What is known to be wrong or missing, such as effects that are not available beside LiteLights. |
| [CHANGELOG.md](../CHANGELOG.md) | What each version brought, in short. |
| `changes/` | One detailed record per area of work, listed in CHANGES-FROM-UPSTREAM. |
| [RT-DESIGN.md](RT-DESIGN.md) | How hardware ray tracing works, what it costs, and what to expect on other graphics cards. The changes made for it are in [changes/hardware-ray-tracing.md](changes/hardware-ray-tracing.md). |
| [changes/performance-sweep.md](changes/performance-sweep.md) | What the performance pass before the first release changed, with timings before and after. |
| [changes/surface-shading.md](changes/surface-shading.md) | How Faux PBR and raking light work, and how resource packs can correct a block's surface. |
| [changes/bug-sweep.md](changes/bug-sweep.md) | The faults fixed before the first release, what was checked, and what was found and left open. |
| [changes/java-rewrite.md](changes/java-rewrite.md) | How the code went from Kotlin to Java, where to find a class now, how the two versions were compared, and a list of everything the mod registers. |

The comparison, the plan and the optimization list describe upstream v6 at commit `b71936c5`. They are a record of the starting point and are not updated as the fork changes, except for the table at the top of the optimization list. Work done from them is recorded in `changes/`.

## Terms used throughout

- **Upstream**: the original Vibrancy repository.
- **v6**: upstream's unfinished rewrite, at `b71936c5`. The fork is based on it.
- **4.3.8 release** and **4.3.8 tip**: the published version, and the later end of the same branch. They differ in important ways; see the comparison.
- **Raytraced light**: a block light with shadows. In v6 the name is historical, since the shadows come from shadow maps. "Hardware ray tracing" always means the graphics card's ray tracing units.
- **Subtle light**: a cheap block light without shadows.
- **Section** and **region**: a 16 x 16 x 16 block cube, and Sodium's group of 8 x 4 x 8 sections sharing buffers.
