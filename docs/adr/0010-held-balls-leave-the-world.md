# 10. Held balls leave the world

Date: 2026-12-24

## Status

Accepted.

## Context

An intake could sweep a ball along the floor or destroy it, and a flywheel threw whatever touched
it. Nothing sat between the two, so a robot could not collect a ball in one place and shoot it from
another. [ADR-0006](0006-a-cluster-detection-is-an-aim-point.md) records the gap: "Anything that
wants to fire while driving needs a feeder holding balls back from the wheel."

## Decision

**A collected ball is taken out of the physics world, kept in a queue, and put back in the
launcher's mouth when the feeder releases it.** The queue is first in, first out. A `storage` block
beside the intake's `mouth` in `robot-config` turns it on:

```json
"intake": {
  "mouth": { "...": "..." },
  "storage": {
    "intakeDevice": "INTAKE",
    "feederDevice": "feeder",
    "launcher": "flywheel",
    "capacity": 4,
    "secondsPerBall": 0.25
  }
}
```

- `intakeDevice` and `feederDevice` are each a motor or a continuous servo. The mouth collects only
  while `intakeDevice` turns inward, which is positive power after `mirrored` and the OpMode's own
  direction. How fast it turns does not matter.
- `capacity` defaults to 4, the most a ROBOT may CONTROL (manual G407). A full robot collects no
  more.
- With storage, that launcher throws only balls the feeder gave it. An intake and a wheel often
  share the robot's nose, and otherwise a ball would be thrown on the way in. The exception is a
  loose ball lying where the next one would go: once the feeder runs, the wheel throws it to clear
  the way.
- A ball is not fed while the mouth overlaps a wall or a structure.
- A fed ball cannot be collected again until it has left both mouths.
- The wheel still decides the shot. A ball fed to a stopped wheel drops out. At a low mouth it stays
  there and holds up the queue; from a high one it falls clear, and a running intake may collect it
  again.
- A ball keeps its id throughout. `sim/scene` lists the ones aboard under `held`, so a browser that
  connects while a ball is held has its colour and radius when `sim/bodies` names it.
- A scenario starts a ball aboard with `"preload": true`. A robot with less room, or no storage,
  takes what fits and logs the rest.

A `mouth` without `storage` still destroys what it touches, as before.

## Alternatives considered

**Simulate the balls inside the robot.** It would reproduce jams, but only for a robot whose
internal geometry someone had modelled, and an untuned hopper would jam in ways the real one does
not.

## Consequences

A jam or a double feed cannot happen in simulation. An OpMode's recovery from one has to be tested
on the robot.

The example robot has no storage, so its launcher behaves as it did. `match-staging` preloads four
POLLEN, and on the example robot they are logged as left out.
