---
id: platform.devices
title: "Devices: consent and command catalogs"
kind: PLATFORM_DOC
tags: [devices, hardware, consent]
---

# Devices: consent and command catalogs

Devices are instruments or external software described by a spec with a command catalog (typed args, ranges/enums, mutating flag). Simulated demo devices exist (sim-spectrophotometer, sim-thermal-cycler, sim-pipette); mock analyzer or robot arm devices may also be registered.

## Consent flow
1. Request access (scope READ or CONTROL). A DEVICE_CONNECT proposal goes to the safety officer [[platform.safety-officer]]. DENY ends it.
2. Otherwise the user is asked (approve/deny) through user decisions [[platform.user-decisions]].
3. Approved → GRANTED for 8 h; tool device:<deviceId> appears in the lab registry. The master must add device:<id> to the agent's permissions.labs.
Revoked/expired grants are terminal; calls then fail FORBIDDEN. One open grant per (device, agent).

## Commands
LabRequest.operation = command name, args = command args. Order: catalog/range check → active grant (CONTROL for mutating) → DEVICE_COMMAND review for mutating commands → per-device lock (30 s wait) → driver. Idempotent on commandId; journaled.

Pitfalls: read the catalog first and stay inside ranges; prefer read-only commands; reuse the same commandId when retrying. See [[skill.safe-tool-and-device-operation]].
