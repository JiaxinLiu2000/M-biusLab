# ai.mobiuslab.device

Hardware instruments and external software that agents (and their sub-agents) may operate (PLAN S14).

## Responsibilities
- **Registry** (`DeviceService` implements `DeviceRegistry`): devices are described by a `DeviceSpec`
  (kind, driver, connection params, **command catalog** with typed args, ranges/enums and a `mutating` flag).
  Registering a non-simulated driver needs a `DEVICE_CONNECT` safety approval. On registration an icon is
  bound via `visual.IconService.iconFor("device", id, "hardware:<type>"|"software:<type>")` (optional bean).
- **Operation rights** (`DeviceGrant`, scope READ|CONTROL): `requestAccess` always submits a
  `DEVICE_CONNECT` proposal to the safety officer. DENY → grant `DENIED`, the user is not asked. Otherwise
  the user is asked through `tasks.DecisionService` (options `approve`/`deny`, context carries `grantId`).
  The answer is applied by a virtual-thread waiter, by `POST /api/devices/grants/{id}/resolve`, or by the
  30 s sweep — all idempotent compare-and-set transitions. Approve → `GRANTED` for 8 h. Revoke/expiry are
  terminal; one open grant per (device, agent) is enforced by a unique generated column.
- **Commands** (`execute`): hard catalog/range check (before any review) → active grant (CONTROL for
  mutating) → `DEVICE_COMMAND` review for mutating commands → fair per-device lock (30 s wait) → driver.
  Idempotent on `commandId` (in-flight dedupe + unique journal row). Each call opens a `SourceKind.TOOL`
  span with a `TOOL_CALL` event; results are journaled in `device_command`.
- **Agent integration**: when a grant becomes GRANTED, `DeviceLabTool` is registered in `LabRegistry` as
  `device:<deviceId>` (EXCLUSIVE). `LabRequest.operation` = command, `args` = command args. The
  `labPermission` policy (`wiring.GenomeDrivenPolicies`) allows `device:*` tools iff the calling agent holds an
  active GRANTED grant (`DeviceService.hasActiveGrant`) — the grant already encodes safety review + user
  consent, so the genome's `permissions.labs` need not list it. After revoke/expiry every call is FORBIDDEN.
- **Demo seed** (`DeviceBootstrap`): simulated `sim-spectrophotometer`, `sim-thermal-cycler`, `sim-pipette` plus
  the mock lab below (idempotent upsert at startup, kind HARDWARE, icon hint `hardware:<type>`); restores lab
  tools for still-granted devices.

## Mock lab instruments (driver `simulated`, shared `driver.MockLabWorld`)
All results are deterministic (seeded by sample id / stimulus / params). Mutating commands need CONTROL.
Gene analysis:
- `sim-sample-robot` (icon robot-arm): `pick(well)`*, `place(target)`*, `status`. 96-well plate A1..H12;
  A1..B12 pre-filled with the demo samples (`p001`… in id order, else `s-<well>`). Slots `seq-1..4`,
  `qpcr-1..4`, `analyzer-1`. Rejects picking empty locations, a second pick while holding, placing into an
  occupied location. Simulated travel time 5–45 ms.
- `sim-sequencer`: `load_sample(slot 1..4)`* loads the sample in robot slot `seq-<slot>`; `run(read_length
  50..300)`*; `get_reads(sample_id, n 1..200)` → `consensus` + `n` reads (`sequenced_on_instrument` tells if it
  went through load/run; otherwise read length 150). Demo ids return the dataset sequence from
  `mobius.device.demo-dataset` (default `demo/promoters/tasks.jsonl`, absence tolerated) — never the label.
  Other ids get a synthetic 250 bp sequence with a per-sample GC bias.
- `sim-gene-analyzer`: `gc_content`, `kmer_counts(k 1..6)`, `motif_scan(motif ACGT/N wildcard; both strands)`,
  `cpg_ratio` (observed/expected); each takes `sample_id` or a literal `sequence` (≤200 chars). Exact math.
- `sim-qpcr`: `amplify(sample_id, cycles 10..45)`* → 3 Ct replicates (null = undetermined when Ct > cycles).
  Hidden structure: Ct ≈ 34 − 12·min(CpG o/e, 1) ± per-sample offset (high-CpG, promoter-like sequences
  amplify earlier).
Visual neuroscience:
- `sim-stimulus-display`: `show_grating(orientation_deg 0..179, contrast 0..1, duration_ms 100..5000)`*,
  `blank`*, `status`. The grating stays on until blank/next stimulus (duration is nominal metadata).
- `sim-two-photon`: `acquire(duration_s 1..60, fps 1..30)` → ΔF/F traces + `mean_dff` for 12 neurons under the
  current stimulus. Hidden structure: von-Mises orientation tuning (180° period), response ∝ contrast;
  neuron i prefers `seed("neuron:i") mod 180`, sharpness κ 1.5–3.4; neuron 11 is untuned. Noise σ 0.04.
- `sim-ephys-amp`: `record(duration_ms 10..10000, channel 1..32)` → Poisson spike times; rate 3 Hz + 35 Hz ×
  contrast × tuning (each channel has its own preferred orientation, κ 2).
Low vision (low-vision lab use case, `docs/use-case-low-vision.md`); the display state is shared with both trackers:
- `sim-eye-tracker-lab` (icon sensor): `record(duration_s 1..600, hz 250..2000 = 1000)` → up to 2000 gaze samples
  (deg, `label` fixation/saccade/blink; null x/y during blinks), `events`, counts, `mean_fixation_ms`,
  `mean_saccade_amp_deg`, PRL estimate `prl_x_deg/prl_y_deg/prl_ecc_deg` (target − gaze during fixations), `fixation_sd_deg`.
- `sim-vr-headset` (icon sensor): `record(duration_s, hz 60..120 = 90)`, with 0.35° tracker noise (lab 0.01°);
  `set_degradation(type none|blur|contrast|phase-scramble|distortion|scotoma, level 0..1)`*, `status`.
- `sim-gaze-display` (icon stimulus-display): `show_scotoma(radius_deg 0..10)`*, `latency_stats(samples 10..5000 = 400)`
  → median/p95/mean ms and the fraction within the 20 ms budget, `status`.
  Hidden structure: a scotoma of radius r moves fixations to a PRL at (−(r + 2.5°), 0) and adds 0.35° fixation
  dispersion; degradation level s scales fixation duration by 1 + 0.6·s and saccade amplitude by 1 − 0.35·s.

## Main classes
`DeviceSpec`, `DeviceInfo`, `DeviceRegistry`, `DeviceGrant`, `DeviceCommand`, `DeviceStore`/`JdbcDeviceStore`
(tables `device`, `device_grant`, `device_command`, V16), `DeviceService`, `DeviceLabTool`, `DeviceBootstrap`.
Subpackages: `driver` (drivers), `web` (REST).

## Dependencies
common, monitor, safety (`SafetyGate` via `ObjectProvider`), tasks (`DecisionService`), lab (`LabRegistry`),
visual (`IconService`, optional), workspace (CLI working dirs).

## Threading
Service is thread-safe: per-device fair `ReentrantLock`, `ConcurrentHashMap` in-flight map, DB
compare-and-set for grant transitions. Device I/O deliberately happens inside the device lock (serializing
the instrument is the purpose); safety reviews and user questions happen outside it.

Halt: `execute` refuses commands by agents of a halted project (`SAFETY_DENIED`) via the optional `safety.incident.HaltGuard`.
