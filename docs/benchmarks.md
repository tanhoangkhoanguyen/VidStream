# Benchmarks

## Job queue: claim under contention (#105)

`JobQueueCommitIT.concurrentClaimersTakeEachJobExactlyOnce`: 5,000 jobs, 100 virtual-thread claimers, each on its own connection, loop claim → complete (no work) until the queue is empty.

Setup: Windows 11 laptop (12 logical cores), Docker Desktop, `postgres:17` with `fsync=off`. 10 runs, 2026-11-16.

| Metric | Median | Range |
|---|---|---|
| Duplicate claims | 0 | 0 in every run |
| Throughput (claim + complete) | 759 jobs/s | 577–1,274 |
| Claim latency p50 | 57 ms | 34–65 ms |
| Claim latency p99 | 357 ms | 227–453 ms |

Needed: a CHUNK job runs for minutes, so even 10 workers claim well under 1 job/s. Latency comes from 100 claimers contending for the head of the same index; real workers are far fewer.

Rerun: `./gradlew :server:integrationTest --rerun --tests '*JobQueueCommitIT.concurrent*'`, then read the `BENCHMARK` line in the test output.

## Workers: throughput by worker count (#113)

`WorkerEndToEndIT.throughputByWorkers`: the web node and 1, 2 or 3 one-slot workers, each its own application, all on one machine, over the HTTP API. Each run: 4 generated 720p videos of 120 s (H.264, `moov` at the end), served with Range like Box: 4 PROBE and 24 CHUNK jobs, clips uploaded to Garage.

Setup: Windows 11 laptop (12 logical cores), Docker Desktop. 2026-11-23.

| Workers | Wall time | Video s / s | Machine CPU |
|---|---|---|---|
| 1 | 52.3 s | 9.19 | 80% |
| 2 | 42.7 s | 11.25 | 93% |
| 3 | 42.1 s | 11.40 | 97% |

One worker already takes most of the CPU: x264 is multithreaded. Past 2 workers the machine is saturated, so throughput stops growing. The bottleneck is CPU, not the queue or the API, and workers add throughput only with their own machines. Scaling across machines is measured with the GCP workers (#162), below.

Failure scenarios, each passing 5 runs in a row:
- Worker killed mid-chunk: its lease holds the chunk until it expires, then another worker redoes it; no duplicate clip, and the killed worker's late report is refused (`WorkerEndToEndIT`).
- Stale worker's late CHUNK commit: rejected; its uploads are never referenced and the sweep deletes them (`ChunkIT`).
- All chunks of a video committing at once: exactly one makes the units, 20 rounds per run (`ChunkCommitIT`).

Rerun: `VIDSTREAM_BENCHMARK=true ./gradlew :server:integrationTest --rerun --tests '*WorkerEndToEndIT.throughputByWorkers'`, then read the `BENCHMARK` lines in the test output.

## GCP workers: one queue, 1 to 3 VMs (#162)

Production stack (v0.1.2): the web host on GCP (`e2-standard-4`), workers on Spot `t2d-standard-8`, 2 slots each. Real videos from Box: 20 h clipped over the three phases. 2026-12-15.

Phases on one queue, the worker count changed between them; each measured in steady state (first 3 min after a change dropped). Throughput: video seconds clipped per second, from the committed clips.

| VMs | Video s / s | Per VM | Worker CPU | Web host CPU |
|---|---|---|---|---|
| 1 | 8.8 | 8.8 | 95–97% | 9–16% |
| 2 | 13.7 | 6.9 | 92–97% | 9–16% |
| 3 | 18.7 | 6.2 | 92–97% | 9–16% |

- Throughput grows with VMs: every worker stays CPU-bound, the web host (API, Garage, Postgres) near idle, so nothing shared limits 3 VMs.
- Per VM is not a scaling efficiency: phases clipped different videos, and speed depends on the source (one VM averaged 6.0 video s / s over a whole 28 h folder, on v0.1.1). Same-video runs: below.
- No failed jobs. Scaled from 3 to 1 VM, the 2 deleted VMs released their 4 jobs at once, attempts not counted.
- Cost: an hour of video takes 0.11–0.17 VM-hours; clips take 0.5 GB per hour of video.

### Same videos, 1 to 3 VMs

Each run its own dataset of the same 24 videos: 10 min each (4 h), cut from *Tears of Steel* (Blender Foundation, CC BY; 1280×534, 24 fps), each a distinct file so none is a duplicate. One CHUNK per video: 24 chunks split evenly over 2, 4 and 6 slots. VMs up before the scan. Time: from discovery (the web's log) to the 24th video imported, polled every 10 s (up to 3% of the shortest run). 2026-12-15.

| VMs | Time | Speedup | Efficiency | Video s / s | Worker CPU | Web host CPU |
|---|---|---|---|---|---|---|
| 1 | 16 min 43 s | 1.00 | 100% | 14.4 | 79% | 24% |
| 2 | 8 min 34 s | 1.95 | 98% | 28.0 | 77–78% | 22% |
| 3 | 5 min 52 s | 2.85 | 95% | 40.9 | 76–80% | 20% |

- Near-linear: the queue, API and Garage on one `e2-standard-4` keep up with 3 VMs at about a fifth of its CPU.
- No failed jobs.
