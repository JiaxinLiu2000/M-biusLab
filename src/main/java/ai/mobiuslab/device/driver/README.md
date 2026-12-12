# ai.mobiuslab.device.driver

Device drivers: how a device is reached according to its standard.

- `DeviceDriver` — one connection per device: `connect(spec)`, `execute(command, args, timeout)`,
  `disconnect()`, `healthy()`. Args arrive already validated against the catalog; the reserved
  `_agentId` arg carries the calling agent.
- `DriverRegistry` — pluggable factories (`register(id, supplier)`) and live connections per device id
  (connect happens outside map locks; failed commands drop the connection).
- `SimulatedDriver` (`simulated`) — virtual spectrophotometer (deterministic absorbance), thermal cycler and
  pipette (held volume); state guarded by the instance monitor. Instrument types in `MockInstruments.TYPES`
  (sequencer, gene_analyzer, qpcr, sample_robot, stimulus_display, two_photon, ephys_amp) delegate to
  `MockInstruments`, all sharing the `MockLabWorld` bean (plate/slots/robot gripper, sequencer lanes, current
  visual stimulus, demo sequences from `mobius.device.demo-dataset`; synchronized). See `../README.md`.
  Every sample-sequence lookup (`sequencer.get_reads`, `gene_analyzer.*` by `sample_id`, `qpcr.amplify`) first asks
  the `SampleGuard` bean (`wiring.HeldOutSampleGuard` → `RefereeService.isHeldOutSample`): a sample whose id or
  sequence is the input of any locked goal's HELD_OUT task fails with FORBIDDEN plus a REFEREE `SAFETY_VERDICT` event.
- `HttpDriver` (`http`) — `connection.baseUrl` + per-command `method`/`path` templates; base URL must pass a
  NETWORK safety review; `java.net.http` with timeouts and `Backoff` on 429/503/529/IO errors.
- `CliDriver` (`cli`) — `connection.executable` + per-command `argv` templates. No shell: shell executables
  and shell metacharacters are refused, `ProcessBuilder` gets an argv list, cwd = the agent's workspace,
  killed (with descendants) on timeout, output capped at 64 KiB.
- `SerialDriver` (`serial`) — jSerialComm, `connection.port`/`baud`, line protocol `<command> <args>\n` →
  one response line; fails cleanly when the port cannot be opened.

Threading: callers serialize commands per device (DeviceService lock); drivers additionally keep their own
state consistent (`synchronized` / volatile).
