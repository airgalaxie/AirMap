# Render performance

## Adaptive rendering

Paper and Fabric use the same adaptive controller in the Core:

```yaml
render-performance-auto: normal
render-performance-controller: adaptive
render-performance-auto-log-changes: false
```

The controller starts with one worker and a modest data budget, sampling every
five seconds. It adjusts the existing shared full/update parallelism, update
queue rate and chunk allowance. Normal throughput optimization **never adds a
fullrender pause**. Fullrender and updates retain their shared admission bound.
`parallelrendercnt`, when positive, is the optional worker ceiling; otherwise
the available processor count is the ceiling. `maxchunkspertick` is the chunk
allowance ceiling. These are limits, not throughput or utilization targets.

During discovery, worker/data capacity grows in bounded proportional steps;
the measured data wait and update mix determine which existing control to try.
A coarse step that harms throughput or TPS is rolled back, and the remaining
interval is refined instead of repeatedly trying the same excessive load.
An increase needs useful throughput gains in **two consecutive comparable
measurement windows**, without average TPS falling by more than 0.5 from its
baseline. The gain must exceed both 3% and twice the observed relative standard
error of sample throughput above tile-completion counting noise. Regular sparse
completions are therefore not mistaken for changing load. In-flight tiles that
outlast a window retain elapsed measurement time and pending trials. Very noisy
windows do not establish a stable point.
Confirmed discovery steps can follow immediately, without an extra idle or
settling window. There is no fixed tiles/s, worker count or TPS optimization
target. Search time depends on the profile, workload and available capacity;
there is no guarantee of a global optimum or a fixed convergence time.

Once further changes stop helping, the controller **holds the proven point**.
It does not periodically retry rejected capacity just because time has elapsed.
A renewed search requires a sustained change in throughput, world-data share,
full/update mix or estimated external CPU load, or an administrative limit
change. Context changes must persist across two consistently changed windows;
an isolated player join or opposite throughput fluctuations do not restart the
search. External-load/mix changes during a trial make it inconclusive: the last
settings are restored and new trials wait three measurement windows. Rendering
continues throughout this wait. Busy CPU alone holds acceleration; it never
pauses rendering. Missing measurements do not count as healthy zeroes.

Sustained TPS deterioration relative to the proven point, or elevated heap/GC
pressure, first invites a small reduction of the relevant existing budget.
The controller waits at least two windows and tolerates transient foreign load.
Such a reduction must demonstrate sustained TPS/throughput or CPU-efficiency
benefits; an ineffective reduction is not repeated at the same TPS situation.
No normal probe-down introduces fullrender delays. Following a useful reduction,
its lower working point is retained while the extra load persists. Returning to
the remembered point requires sustained relief. Recovery from TPS/heap/GC
protection also retains that destination but starts with a small budget and
restores capacity in measured steps, rather than jumping straight to the former
load. Known recovery steps may preserve throughput with essentially unchanged
CPU instead of needing a new gain on an irrelevant budget axis. The admin
ceilings and all safety pauses remain binding during discovery and recovery.

[TPS protection](#tps-protection) bounds adaptive experiments.
High CPU use alone never pauses the adaptive renderer. The separate safety governor pauses new full/update work and
zoom-out scheduling after three consecutive samples with heap use at least 97%
and reported GC time at least 15% of elapsed time. It resumes at one worker after
six samples below 88% heap and 8% GC time. Unsupported measurements remain
unknown, not zero. Existing manual pauses and world-unload behavior remain.

Metrics separate world-data acquisition wall time from the existing render/output
call. The latter still includes image calculation, PNG/other encoding, hashing,
locking and storage. Thread CPU time versus wall time gives a CPU/wait indication;
it does **not** identify storage time precisely. No renderer, image encoder, hash
or storage implementation is changed. The Paper snapshot adapter consumes the
Core's soft copy budget (0.25–4 ms, depending on the current chunk allowance);
individual copies cannot be preempted. Fabric retains its existing data retrieval
mechanism and benefits from shared admission/rate control, but does not yet
consume that per-context copy budget. This change does not establish Folia support.

Profiles `conservative`, `normal` and `aggressive` select experiment windows of
60, 30 and 15 seconds. `true` aliases `normal`. `false` disables automatic tuning
and keeps the existing manual limits and TPS pause settings.

For a staged rollout, first select `render-performance-controller: observe` and
enable decision logging. The previous automatic controller remains in charge;
adaptive proposals are labelled as unapplied and cannot establish their effect.
Then select `adaptive` and compare throughput, tick health and rollback decisions
under representative fullrender and update workloads. `legacy` selects only the
previous controller, including its CPU/TPS-based pauses. No configuration is
rewritten. The absence of the new controller key selects `adaptive`.

Runtime decisions are logged only when `render-performance-auto-log-changes` is
true. They include limits, measured throughput, data share, render/output CPU
share, TPS, JVM/environment CPU, heap and GC time. CPU outside the JVM is only
estimated from environment minus process CPU; container scope and measurement
windows may differ. Decisions also appear in the render statistics command.

## TPS protection

In adaptive mode the initial TPS limits are **slow=18, critical=12**; no new
configuration keys or migration are required. They are protection thresholds,
not TPS targets:

| Protection stage | New render work |
|:--|:--|
| `NORMAL` | Normal adaptive capacity experiments within the worker and chunk ceilings. |
| `SLOW` | At most one shared worker, at most five chunk loads per tick, updates admitted at most once per second, and at least one second between fullrender batches. Waiting updates take priority over waiting fullrender work. |
| `CRITICAL` | Fullrender/radius/bulk updaterender waits; eligible update-queue tiles continue with the same one-worker, five-chunk, once-per-second budget. Zoom-out processing waits as well. |

Entering a lower stage requires TPS **below** its threshold. Recovery requires
TPS at least **0.5 above** that threshold (12.5 / 18.5 with the defaults).
Missing/non-finite TPS measurements do not trigger recovery. Existing adapter
TPS sampling determines reaction time; already admitted tiles finish normally.
“Urgent updates” here means eligible tiles from the existing update queue rather
than bulk renders: no new urgency classification or queue is introduced.
Existing tile update delays and deduplication remain in effect. The one-second
admission limit also applies to previously dequeued tiles retrying for capacity;
it is an admission rate limit, not a guaranteed tile completion time.

### Platform-specific TPS sampling

AirMap uses platform-specific TPS measurements to supply the shared
render performance controller.

| Platform | TPS source | Sampling frequency |
|:--|:--|:--|
| Paper | Paper's one-minute TPS average | At most once per second |
| Fabric | Locally calculated exponential moving average of server tick intervals | Every server tick |

#### Paper

AirMap retrieves the server's one-minute TPS average at most once per
second to reduce server-thread overhead associated with repeated TPS
calculations.

Chunk snapshot processing continues on every server tick independently
of TPS sampling.

#### Fabric

AirMap calculates TPS locally using an exponential moving average of
elapsed server tick intervals, retaining 99% of the previous average
and incorporating 1% of the latest interval.

The average tick duration is initialized to 50 milliseconds,
corresponding to a nominal server performance of 20 TPS. This prevents
artificially inflated TPS readings during cold starts.

The measured average is preserved across plugin reloads.

#### Protection response

Both platforms use the shared render performance controller and its
existing protection thresholds. Differences in measurement frequency
and averaging can affect how quickly protection stages respond to
changes in server performance.

No additional configuration is required.

## Runtime overrides and worker ceilings

`parallelrendercnt` is an upper bound, not a request to keep that many workers
busy. In adaptive mode an increase allows subsequent measured experiments; it
does not immediately force higher concurrency. Fullrender and updates share the
bound across worlds. A reduction stops further admissions until existing work
fits the new budget. Executor capacity is increased before publishing a higher
limit and reduced only after old reservations drain, so parents can still join
their children. Idle executor threads may expire after 30 seconds; no additional
periodic task or separate performance controller is created.

The configured profile and controller mode are preserved. In `legacy`/`observe`
and with `render-performance-auto: false`, the worker command also applies a
shared ceiling; the TPS command enables the new TPS protection explicitly.
Without a TPS override those modes retain their original TPS policy (`CONFIG`
in status). Reset restores that policy. In legacy/observe mode the existing
controller may impose stronger fullrender/zoom-out safety pauses; these are
shown separately in status. In manual mode the TPS override replaces the old
TPS render pauses until reset. Existing explicit `/dynmap pause` requests,
world unload/shutdown handling and the adaptive heap/GC safety governor remain
authoritative. Heap/GC safety can pause **all** adaptive rendering, including
critical updates; commands cannot disable it. Individual expensive tiles or
world-data copies cannot be preempted, so the budgets do not guarantee a fixed
upper bound on their execution time. Flat and Surface rendering are unchanged.

See [commands and permissions](COMMANDS.md#airmap-runtime-performance-commands)
for the administrative interface. Existing installations retain their
configuration files. Use `render-performance-auto: false` to keep manual
limits authoritative and compare settings with the
[default configuration reference](CONFIGURATION.md#default-configuration-reference).
